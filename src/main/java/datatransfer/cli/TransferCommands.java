package datatransfer.cli;

import datatransfer.archive.*;
import datatransfer.conflict.*;
import datatransfer.decision.*;
import datatransfer.execution.*;
import datatransfer.recovery.*;
import datatransfer.mapping.*;
import datatransfer.sqlclient.*;
import datatransfer.codec.OracleTextRules;
import datatransfer.model.*;
import datatransfer.oracle.*;
import datatransfer.profile.*;
import datatransfer.selection.SelectionPlanner;
import java.io.IOException;
import java.nio.file.Path;
import java.nio.file.Files;
import java.sql.SQLException;
import java.security.GeneralSecurityException;
import java.util.*;

/**
 * Oracle Data Transfer paket, karar, uygulama ve kurtarma komutlarını gerçek servislere bağlar.
 * Her komut kendi bağlantılarını ve anahtar deposunu kapatır. Açık trigger gövdesini yalnız inceleme komutu verir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class TransferCommands {
    private final OperatorConfig config;
    private final CredentialProvider credentials;
    private final InteractiveDecisionConsole.Terminal terminal;
    TransferCommands(OperatorConfig config,CredentialProvider credentials,InteractiveDecisionConsole.Terminal terminal){this.config=Objects.requireNonNull(config);this.credentials=Objects.requireNonNull(credentials);this.terminal=terminal;}
    Result execute(String command,Map<String,String> options)throws IOException,SQLException,GeneralSecurityException {
        return switch(command) {
            case "inspect"->inspect(profile(options.get("--profile")),MetadataSide.valueOf(options.get("--side").toUpperCase(Locale.ROOT)));
            case "export"->export(profile(options.get("--profile")),Path.of(options.get("--output")));
            case "verify"->verify(Path.of(options.get("--package")));
            case "review-triggers"->reviewTriggers(Path.of(options.get("--package")));
            case "preview"->preview(Path.of(options.get("--package")),Path.of(options.get("--output")),options.get("--approved-triggers"));
            case "report"->options.containsKey("--journal")?runReport(Path.of(options.get("--journal"))):report(Path.of(options.get("--preview")));
            case "decide"->decide(Path.of(options.get("--package")),Path.of(options.get("--preview")),options.containsKey("--choices")?Path.of(options.get("--choices")):null,Path.of(options.get("--output")),options.containsKey("--revision")?Long.parseLong(options.get("--revision")):1);
            case "apply"->apply(Path.of(options.get("--package")),Path.of(options.get("--plan")),options.get("--confirm-plan"),options.getOrDefault("--mode","jdbc"),options.get("--client"));
            case "render-sql"->renderSql(Path.of(options.get("--package")),Path.of(options.get("--plan")),options.get("--confirm-plan"),options.get("--allow-plaintext"));
            case "reconcile"->reconcile(Path.of(options.get("--journal")));
            case "cleanup"->cleanup(options.get("--runs"),options.get("--confirm-cleanup"));
            default->throw new InputRejected();
        };
    }
    private Result inspect(Profile profile,MetadataSide side)throws IOException,SQLException {
        try(var session=new OracleConnector(credentials).open(side==MetadataSide.SOURCE?config.source():config.target())) {
            var metadata=new OracleMetadataReader().inspect(session,profile,side);var capabilities=new OracleCapabilities().check(metadata,profile);
            var tables=new ArrayList<Map<String,Object>>();
            for(var table:metadata.tables().values().stream().sorted(Comparator.comparing((TableMetadata value)->value.table().owner()).thenComparing(value->value.table().name())).toList()) {
                var columns=table.columns().values().stream().sorted(Comparator.comparingInt(ColumnMetadata::ordinal))
                    .map(column->Map.of("name",column.name(),"dataType",column.dataType(),"nullable",column.nullable(),"identity",column.identity())).toList();
                tables.add(Map.of("table",table.table(),"columns",columns,"constraints",table.constraints()));
            }
            // Trigger gövdesi, varsayılan SQL ifadesi, seçim filtresi ve iş verisi rapora taşınmaz.
            return new Result(capabilities.supported()?0:2,Map.of("identity",metadata.identity(),"side",side,"tables",tables,
                "issues",capabilities.issues().stream().map(issue->Map.of("code",issue.code(),"path",issue.path())).toList()));
        }
    }
    private Result export(Profile profile,Path output)throws IOException,SQLException,GeneralSecurityException {
        var settings=config.packageKeys();
        try(var keys=openKeys(settings);var session=new OracleConnector(credentials).open(config.source())) {
            var metadata=new OracleMetadataReader().inspect(session,profile,MetadataSide.SOURCE);
            if(!new OracleCapabilities().check(metadata,profile).supported())throw new InputRejected();
            try(var selection=new SelectionPlanner().select(session,profile,metadata)) {
                var result=new PackageWriter().write(selection,keys.recipient(settings.recipientId()),keys.signing(settings.signingId()),output);
                return new Result(0,Map.of("packageId",result.packageId(),"sha256",result.sha256(),"rowCount",result.rowCount(),"payloadBytes",result.payloadBytes(),"fileBytes",result.fileBytes()));
            }
        }
    }
    private Result verify(Path archive)throws IOException {
        try(var keys=openKeys(config.packageKeys())) {
            try(var verified=new PackageVerifier().verify(archive,keys)) {
                return new Result(0,Map.of("packageId",verified.manifest().packageId(),"sha256",verified.sha256(),"rowCount",verified.manifest().rowCount(),"payloadBytes",verified.manifest().payloadBytes()));
            }catch(IOException|IllegalArgumentException failure){throw new InputRejected();}
        }
    }
    private Profile profile(String path)throws InputRejected {
        try{return new ProfileLoader().read(Path.of(path));}catch(IOException|RuntimeException failure){throw new InputRejected();}
    }
    private Result reviewTriggers(Path archive)throws IOException,SQLException {
        try(var keys=openKeys(config.packageKeys());var source=verifiedPackage(archive,keys);var session=new OracleConnector(credentials).open(config.target())) {
            var reader=new OracleMetadataReader();var profile=source.manifest().profile();var metadata=reader.inspect(session,profile,MetadataSide.TARGET);
            var triggers=new ArrayList<Map<String,Object>>();long characters=0;
            for(var table:metadata.tables().values().stream().sorted(Comparator.comparing((TableMetadata value)->value.table().owner()).thenComparing(value->value.table().name())).toList()) {
                for(var trigger:table.triggers()) {
                    if(triggers.size()>=1024)throw new InputRejected();
                    var text=trigger.bodyVisible()?reader.reviewTrigger(session,table.table(),trigger):null;
                    if(text!=null){characters+=text.body().length()+text.definition().length();if(characters>4_194_304)throw new InputRejected();}
                    var item=new LinkedHashMap<String,Object>();item.put("table",table.table());item.put("owner",trigger.owner());item.put("name",trigger.name());
                    item.put("type",trigger.type());item.put("event",trigger.event());item.put("enabled",trigger.enabled());item.put("bodyVisible",trigger.bodyVisible());
                    item.put("bodyHash",trigger.bodyHash());item.put("writtenColumns",new TreeSet<>(trigger.writtenColumns()));
                    item.put("body",text==null?null:text.body());item.put("definition",text==null?null:text.definition());triggers.add(item);
                }
            }
            var hashes=new PreviewHashes();if(!hashes.metadata(metadata).equals(hashes.metadata(reader.inspect(session,profile,MetadataSide.TARGET))))throw new InputRejected();
            source.verifyUnchanged();
            return new Result(0,Map.of("target",metadata.identity(),"triggers",triggers,"approvalTemplate",new TriggerApprovals().template(source.sha256(),metadata),
                "reviewNotice","Gövde açık metindir. Çağrılan kodu, autonomous transaction ve dış sistem etkilerini ayrıca inceleyin. Onay bunların güvenli olduğunu otomatik kanıtlamaz."));
        }
    }
    private Result preview(Path archive,Path output,String approvalPath)throws IOException,SQLException,GeneralSecurityException {
        var settings=config.operatorKeys();
        try(var packageKeys=openKeys(config.packageKeys());var operatorKeys=openKeys(settings)) {
            requireSeparateKeys(packageKeys,operatorKeys);
            try(var source=verifiedPackage(archive,packageKeys);var session=new OracleConnector(credentials).open(config.target())) {
                var profile=source.manifest().profile();var metadata=new OracleMetadataReader().inspect(session,profile,MetadataSide.TARGET);Preview preview;
                Set<String> approved=Set.of();
                if(approvalPath!=null)try{approved=new TriggerApprovals().read(Path.of(approvalPath),source.sha256(),metadata);}catch(IOException|IllegalArgumentException failure){throw new InputRejected();}
                try{preview=new ConflictScanner().preview(session,source,profile,metadata,approved);}catch(IllegalArgumentException failure){throw new InputRejected();}
                var descriptor=new OperatorDocumentStore().write(OperatorDocumentStore.Kind.PREVIEW,
                    stream->new PreviewCodec().write(preview,stream,TransferLimits.defaults().maxUncompressedBytes()),TransferLimits.defaults().maxUncompressedBytes(),
                    operatorKeys.recipient(settings.recipientId()),operatorKeys.signing(settings.signingId()),output);
                return new Result(0,Map.of("documentId",descriptor.documentId(),"sha256",descriptor.sha256(),"previewHash",new PreviewHashes().preview(preview),
                    "rowCount",preview.rows().size(),"targetScn",preview.targetScn(),"target",preview.target().identity()));
            }
        }
    }
    private Result report(Path path)throws IOException {
        try(var keys=openKeys(config.operatorKeys())) {
            try(var document=new OperatorDocumentStore().open(path,OperatorDocumentStore.Kind.PREVIEW,keys,TransferLimits.defaults().maxUncompressedBytes());var stream=document.openStream()) {
                var preview=new PreviewCodec().read(stream,TransferLimits.defaults().maxUncompressedBytes());document.verifyUnchanged();
                return new Result(0,new ConflictConsole().report(preview));
            }catch(IOException|IllegalArgumentException failure){throw new InputRejected();}
        }
    }
    private VerifiedPackage verifiedPackage(Path archive,KeyProvider keys)throws InputRejected {
        try{return new PackageVerifier().verify(archive,keys);}catch(IOException|IllegalArgumentException failure){throw new InputRejected();}
    }
    private Result decide(Path archive,Path previewPath,Path choicesPath,Path output,long revision)throws IOException,SQLException,GeneralSecurityException {
        if(choicesPath==null&&terminal==null)throw new InputRejected();
        var settings=config.operatorKeys();long maximum=TransferLimits.defaults().maxUncompressedBytes();
        try(var packageKeys=openKeys(config.packageKeys());var operatorKeys=openKeys(settings)) {
            requireSeparateKeys(packageKeys,operatorKeys);
            try(var source=verifiedPackage(archive,packageKeys);var document=previewDocument(previewPath,operatorKeys);var stream=document.openStream()) {
                Preview preview;ExecutionPlan plan;
                try{preview=new PreviewCodec().read(stream,maximum);}catch(IOException|IllegalArgumentException failure){throw new InputRejected();}
                document.verifyUnchanged();
                if(choicesPath==null) {
                    plan=new InteractiveDecisionConsole().decide(preview,source,revision,terminal);
                    if(plan==null)return new Result(0,Map.of("cancelled",true));
                }else {
                    DecisionSet choices;
                    try(var input=Files.newInputStream(choicesPath)){choices=new OperatorChoices().read(input,preview);}catch(IOException|IllegalArgumentException failure){throw new InputRejected();}
                    plan=new DecisionPlanner().build(preview,choices,source.manifest().profile(),source);
                }
                var decisions=plan.decisions();
                document.verifyUnchanged();plan.requireCurrent(preview,decisions,source);
                var descriptor=new OperatorDocumentStore().write(OperatorDocumentStore.Kind.PLAN,plain->{
                    new PlanDocumentCodec().write(preview,decisions,plain,maximum);document.verifyUnchanged();source.verifyUnchanged();
                },maximum,operatorKeys.recipient(settings.recipientId()),operatorKeys.signing(settings.signingId()),output);
                var counts=new TreeMap<String,Long>();plan.rows().values().forEach(row->counts.merge(row.action().name(),1L,Long::sum));
                return new Result(0,Map.of("documentId",descriptor.documentId(),"sha256",descriptor.sha256(),"planHash",plan.hash(),
                    "previewHash",decisions.previewHash(),"decisionRevision",decisions.revision(),"rowCount",plan.rows().size(),"actions",counts,"target",decisions.target()));
            }
        }
    }
    private OperatorDocumentStore.VerifiedDocument previewDocument(Path path,KeyProvider keys)throws InputRejected {
        try{return new OperatorDocumentStore().open(path,OperatorDocumentStore.Kind.PREVIEW,keys,TransferLimits.defaults().maxUncompressedBytes());}
        catch(IOException|IllegalArgumentException failure){throw new InputRejected();}
    }
    private Result apply(Path archive,Path planPath,String confirmation,String mode,String clientPath)throws IOException,SQLException,GeneralSecurityException {
        if(!mode.equals("jdbc")&&config.target().tls()!=null)try{OracleTlsContext.validate(config.target().tls(),credentials);}catch(IOException failure){throw new InputRejected();}
        ApplyResult outcome=null;var settings=config.operatorKeys();long maximum=TransferLimits.defaults().maxUncompressedBytes();
        try(var packageKeys=openKeys(config.packageKeys());var operatorKeys=openKeys(settings)) {
            requireSeparateKeys(packageKeys,operatorKeys);
            try(var source=verifiedPackage(archive,packageKeys);var document=planDocument(planPath,operatorKeys);var stream=document.openStream()) {
                PlanDocumentCodec.Inputs inputs;
                try{inputs=new PlanDocumentCodec().read(stream,maximum);}catch(IOException|IllegalArgumentException failure){throw new InputRejected();}
                var plan=new DecisionPlanner().build(inputs.preview(),inputs.decisions(),source.manifest().profile(),source);
                document.verifyUnchanged();plan.requireCurrent(inputs.preview(),inputs.decisions(),source);
                if(!plan.hash().equals(confirmation))throw new InputRejected();
                ClientExecutable client=mode.equals("jdbc")?null:ClientExecutable.inspect(Path.of(clientPath),ClientExecutable.Kind.valueOf(mode.toUpperCase(Locale.ROOT)));
                var workspace=OperatorWorkspace.openOrCreate(config.workspace());var binding=RunBinding.from(UUID.randomUUID(),plan);
                try(var guard=LocalRunGuard.acquire(workspace.claims(),binding)) {
                    var run=workspace.createRun(binding.runId());
                    try(var journal=EncryptedRunJournal.create(run.journal(),binding,operatorKeys.recipient(settings.recipientId()),operatorKeys.signing(settings.signingId()))) {
                        if(client==null) {
                            var session=new OracleConnector(credentials).open(config.target());
                            // Belirsiz commit sonrasında OracleSession.close üzerinden ayrıca rollback gönderilmez.
                            try(var connection=session.connection()) {
                                workspace.requireSafe();document.verifyUnchanged();guard.requireHeld(binding);
                                outcome=new ApplyEngine().apply(session,plan,source,journal,guard);
                            }
                        }else {
                            ScriptArtifact artifact;
                            try(var allocation=new OracleConnector(credentials).open(config.target())) {
                                var metadata=new OracleMetadataReader().inspect(allocation,plan.profile(),MetadataSide.TARGET);
                                var capabilities=new SqlClientCapabilities().check(plan,metadata);if(!capabilities.supported())throw new PlanValidationException(capabilities.issues());
                                if(!new OracleReferenceReader().inspect(allocation,metadata.tables().keySet()).equals(plan.preview().references()))throw new InputRejected();
                                var mappings=new KeyMappingStore(plan);var allocator=new KeyAllocator(allocation,mappings);
                                workspace.requireSafe();document.verifyUnchanged();
                                for(var entry:plan.rows().entrySet())if(entry.getValue().action()!=DecisionAction.SKIP_EXCLUDE) {
                                    guard.requireHeld(binding);allocator.allocate(entry.getKey());
                                }
                                artifact=new SqlScriptRenderer(OracleTextRules.read(allocation.connection())).render(plan,mappings,source);
                            }
                            workspace.requireSafe();document.verifyUnchanged();guard.requireHeld(binding);
                            outcome=new SqlClientRunner(config.target(),credentials,workspace.clients(),java.time.Duration.ofSeconds(30)).run(client,artifact,journal,guard);
                        }
                    }
                }
            }
        }catch(IOException|SQLException|GeneralSecurityException|RuntimeException failure) {
            // Bilinen veritabanı sonucu dosya, bağlantı veya kilit kapanış hatasıyla kaybolmaz.
            if(outcome!=null)return applyReport(outcome,false);throw failure;
        }
        return applyReport(outcome,true);
    }
    /** Açık dosya izni ve tam plan onayı sonrasında ID'leri kalıcı kaydeder. İş DML'i çalıştırmaz ve elle sonucu varsaymaz. */
    private Result renderSql(Path archive,Path planPath,String confirmation,String allow)throws IOException,SQLException,GeneralSecurityException {
        if(!"true".equals(allow))throw new InputRejected();var settings=config.operatorKeys();long maximum=TransferLimits.defaults().maxUncompressedBytes();
        try(var packageKeys=openKeys(config.packageKeys());var operatorKeys=openKeys(settings)) {
            requireSeparateKeys(packageKeys,operatorKeys);
            try(var source=verifiedPackage(archive,packageKeys);var document=planDocument(planPath,operatorKeys);var stream=document.openStream()) {
                PlanDocumentCodec.Inputs inputs;
                try{inputs=new PlanDocumentCodec().read(stream,maximum);}catch(IOException|IllegalArgumentException failure){throw new InputRejected();}
                var plan=new DecisionPlanner().build(inputs.preview(),inputs.decisions(),source.manifest().profile(),source);
                document.verifyUnchanged();plan.requireCurrent(inputs.preview(),inputs.decisions(),source);if(!plan.hash().equals(confirmation))throw new InputRejected();
                var workspace=OperatorWorkspace.openOrCreate(config.workspace());var binding=RunBinding.from(UUID.randomUUID(),plan);
                try(var guard=LocalRunGuard.acquire(workspace.claims(),binding)) {
                    var run=workspace.createRun(binding.runId());
                    try(var journal=EncryptedRunJournal.create(run.journal(),binding,operatorKeys.recipient(settings.recipientId()),operatorKeys.signing(settings.signingId()));var allocation=new OracleConnector(credentials).open(config.target())) {
                        new JournalPlanWriter().prepare(journal,plan);var schema=SqlSchemaGuard.capture(allocation,plan);
                        var insertTables=new HashSet<TableId>();var targets=new HashMap<TableId,TableId>();plan.profile().tables().forEach(table->targets.put(table.table(),table.target()));
                        plan.rows().forEach((id,decision)->{if(decision.action()==DecisionAction.INSERT_NEW||decision.action()==DecisionAction.INSERT_PRESERVE)insertTables.add(targets.get(id.table()));});
                        var readiness=new OracleSegmentReadiness().inspect(allocation,insertTables);if(!readiness.valid())throw new PlanValidationException(readiness.issues());
                        var mappings=new KeyMappingStore(plan);var allocator=new KeyAllocator(allocation,mappings);
                        workspace.requireSafe();document.verifyUnchanged();journal.appendDurable(new RunEvent.State(RunState.APPLYING));
                        for(var entry:plan.rows().entrySet())if(entry.getValue().action()!=DecisionAction.SKIP_EXCLUDE) {
                            guard.requireHeld(binding);
                            journal.appendDurable(new RunEvent.Allocation(allocator.allocate(entry.getKey())));
                        }
                        var text=OracleTextRules.read(allocation.connection());var artifact=new SqlScriptRenderer(text).render(plan,mappings,source);
                        var rewriter=new ReferenceRewriter();for(var id:artifact.operations()) {
                            var row=rewriter.rewrite(source.readRow(id),mappings);
                            journal.appendDurable(new RunEvent.FixedMapping(new KeyMapping(plan.packageId(),id,new TargetRowId(row.table(),row.key()),row.action(),MappingState.ALLOCATED,row.referenceValues())));
                        }
                        var output=new SqlOutputFile(workspace,binding.runId()).write(writer->{
                            guard.requireHeld(binding);workspace.requireSafe();document.verifyUnchanged();
                            new StandaloneSqlRenderer(text).writeTo(artifact,schema,writer);
                            document.verifyUnchanged();artifact.verifyUnchanged();workspace.requireSafe();guard.requireHeld(binding);
                        },maximum);
                        // Elle yürütme gözlenmediği için BeforeImage, RowResult, READY_TO_COMMIT veya terminal durum üretilmez.
                        return new Result(0,Map.of("runId",binding.runId(),"outcome","MANUAL_PENDING","commitConfirmed",false,"planHash",plan.hash(),
                            "sqlFile",output.path().toString(),"sqlSha256",output.sha256(),"sqlBytes",output.byteCount(),"journal",run.journal().toString(),"target",plan.preview().target().identity()));
                    }
                }
            }
        }
    }
    private OperatorDocumentStore.VerifiedDocument planDocument(Path path,KeyProvider keys)throws InputRejected {
        try{return new OperatorDocumentStore().open(path,OperatorDocumentStore.Kind.PLAN,keys,TransferLimits.defaults().maxUncompressedBytes());}
        catch(IOException|IllegalArgumentException failure){throw new InputRejected();}
    }
    private Result applyReport(ApplyResult result,boolean cleanupComplete) {
        int code=switch(result.outcome()) {case COMMITTED->0;case COMMIT_UNKNOWN,ROLLBACK_UNKNOWN->4;case NOT_STARTED,ROLLED_BACK->3;};
        return new Result(code,Map.of("runId",result.runId(),"outcome",result.outcome(),"journalRecorded",result.journalRecorded(),
            "failureCode",result.failureCode(),"cleanupComplete",cleanupComplete));
    }
    private Result runReport(Path path)throws IOException {
        try(var keys=openKeys(config.operatorKeys())) {
            var run=recover(path,keys);var summary=runSummary(run);
            return new Result(terminal(run.state())?0:4,summary);
        }
    }
    private Result reconcile(Path path)throws IOException,SQLException {
        try(var keys=openKeys(config.operatorKeys())) {
            var run=recover(path,keys);
            try(var target=new OracleConnector(credentials).open(config.target())) {
                var observed=new Reconciler().inspect(target,run);var summary=runSummary(run);
                summary.put("observation",observed.observation());summary.put("scn",observed.scn());summary.put("reason",observed.reason());
                summary.put("commitProvenByObservation",false);
                var rows=new ArrayList<Map<String,Object>>();int number=0;
                for(var entry:run.decisions().entrySet()) {
                    number++;var observation=observed.rows().get(entry.getKey());
                    rows.add(Map.of("rowNumber",number,"sourceTable",entry.getKey().table(),"matchesBefore",observation!=null&&observation.matchesBefore(),
                        "matchesAfter",observation!=null&&observation.matchesAfter(),"reason",observation==null?"NOT_OBSERVED":observation.reason()));
                }
                summary.put("rows",rows);
                return new Result(terminal(run.state())&&observed.observation()!=ReconciliationReport.Observation.AMBIGUOUS?0:4,summary);
            }
        }
    }
    private RecoverableRun recover(Path path,KeyProvider keys)throws InputRejected {
        try{return new RunRecovery().load(path,keys);}catch(IOException|IllegalArgumentException failure){throw new InputRejected();}
    }
    private Map<String,Object> runSummary(RecoverableRun run) {
        var summary=new LinkedHashMap<String,Object>();summary.put("runId",run.binding().runId());summary.put("packageId",run.binding().packageId());
        summary.put("planHash",run.binding().planHash());summary.put("target",run.binding().target());summary.put("state",run.state());
        summary.put("recordedState",run.recordedState());summary.put("rowCount",run.binding().rowCount());summary.put("decisionCount",run.decisions().size());
        summary.put("allocationCount",run.allocations().size());summary.put("mappingCount",run.mappings().size());summary.put("fixedMappingCount",run.fixedMappings().size());
        summary.put("reapplyAllowed",false);return summary;
    }
    private boolean terminal(RunState state){return state==RunState.COMMITTED||state==RunState.ROLLED_BACK;}
    private Result cleanup(String selected,String confirmation)throws IOException {
        List<UUID> ids;
        try {
            var tokens=selected.split(",",-1);if(tokens.length<1||tokens.length>100)throw new IllegalArgumentException();
            ids=new ArrayList<>();for(String token:tokens){UUID id=UUID.fromString(token);if(!id.toString().equals(token))throw new IllegalArgumentException();ids.add(id);}
        }catch(RuntimeException failure){throw new InputRejected();}
        try(var keys=openKeys(config.operatorKeys())) {
            WorkspaceCleanup cleaner;WorkspaceCleanup.CleanupPlan plan;
            try{cleaner=new WorkspaceCleanup(OperatorWorkspace.openExisting(config.workspace()),keys);plan=cleaner.plan(ids);}
            catch(IOException|IllegalArgumentException failure){throw new InputRejected();}
            if(confirmation==null)return new Result(0,Map.of("cleanupHash",plan.hash(),"runs",plan.runs(),"requiresConfirmation",true));
            if(!plan.hash().equals(confirmation))throw new InputRejected();WorkspaceCleanup.CleanupResult result;
            try{result=cleaner.execute(plan,confirmation);}catch(IOException|IllegalArgumentException failure){throw new InputRejected();}
            var report=new LinkedHashMap<String,Object>();report.put("cleanupHash",plan.hash());report.put("complete",result.complete());report.put("removedRuns",result.removedRuns());report.put("interruptedRun",result.interruptedRun());
            return new Result(result.complete()?0:3,report);
        }
    }
    private void requireSeparateKeys(Pkcs12KeyProvider packageKeys,Pkcs12KeyProvider operatorKeys)throws GeneralSecurityException,InputRejected {
        if(!Collections.disjoint(moduli(packageKeys),moduli(operatorKeys)))throw new InputRejected();
    }
    private Set<java.math.BigInteger> moduli(Pkcs12KeyProvider keys)throws GeneralSecurityException {
        var values=new HashSet<java.math.BigInteger>();
        for(String id:keys.recipientIds())values.add(keys.recipient(id).key().getModulus());
        for(String id:keys.signingIds())values.add(keys.signing(id).key().getModulus());
        for(String id:keys.trustedSignerIds())values.add(keys.trustedSigner(id).getModulus());
        return values;
    }
    private Pkcs12KeyProvider openKeys(OperatorConfig.KeyStoreSettings settings)throws IOException {
        char[] password=credentials.resolve(settings.passwordRef());
        try{return new Pkcs12KeyProvider(settings.path(),password);}finally{if(password!=null)Arrays.fill(password,'\0');}
    }
    /**
     * Açık veri içermeyen komut raporunu ve doğrulama durumunu birlikte döndürür.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    record Result(int exitCode,Map<String,Object> report){}

    /**
     * Hatalı veya doğrulanamayan komut girdisini ham içerik taşımadan diğer işlem hatalarından ayırır.
     * Date: 2026-11-14
     * @author Mehmet KARACAN
     */
    static final class InputRejected extends IOException {InputRejected(){super("Komut girdisi doğrulanamadı.");}}
}
