package datatransfer.cli;

import datatransfer.archive.*;
import datatransfer.decision.*;
import datatransfer.model.*;
import datatransfer.oracle.*;
import java.nio.file.*;
import java.util.*;

/**
 * Oracle Data Transfer taşınabilir başlatıcısını gerçek Windows konsolunda sınamak için fixture hazırlar.
 * Parametreler odt.cmd yolu ve confirm veya cancel kipidir. Onay akışında birinci kayıt INSERT_PRESERVE seçilir.
 * Canlı Oracle nesnelerini kapatırken temizler. Yerel şifreli kanıtları inceleme için .local altında bırakır.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
public final class InteractiveConsoleAcceptance {
    /** Ayrı ürün sürecine konsolu devreder. Karar sonrasında hedefe yazılmadığını ve plan içeriğini doğrular. */
    public static void main(String[] args) {
        try {
            if(System.console()==null||args.length!=2||!Set.of("confirm","cancel").contains(args[1]))throw new IllegalArgumentException();
            Path launcher=Path.of(args[0]).toAbsolutePath();if(!Files.isRegularFile(launcher))throw new IllegalArgumentException();
            Path directory=Files.createDirectory(Path.of(".local","interactive-console-"+UUID.randomUUID()).toAbsolutePath());
            try(var fixture=new OracleTestFixture();var operator=new OperatorTestEnvironment(directory)) {
                fixture.createTable("_KS","ID NUMBER PRIMARY KEY,NOTE VARCHAR2(100 CHAR)");fixture.createTableWithImmediateSegments("_KT","ID NUMBER PRIMARY KEY,NOTE VARCHAR2(100 CHAR)");
                try(var insert=fixture.connection().prepareStatement("INSERT INTO "+fixture.qualified(fixture.table("_KS"))+" VALUES(1,?)")){insert.setString(1,"Gerçek konsol Çağrı 😀");insert.executeUpdate();}
                fixture.connection().commit();fixture.awaitFlashbackReady("_KS");fixture.awaitFlashbackReady("_KT");
                var table=new TableProfile(fixture.table("_KS"),fixture.table("_KT"),new StableKey(KeyKind.PRIMARY_KEY,List.of("ID")),
                    List.of(OracleTestFixture.column("ID",OracleType.NUMBER,false,true),OracleTestFixture.column("NOTE",OracleType.VARCHAR2,true,false)),List.of(),new IdStrategy(IdStrategyType.PRESERVE,null));
                Path profile=directory.resolve("profile.json"),archive=directory.resolve("package.odt"),preview=directory.resolve("preview.odt"),plan=directory.resolve("plan.odt");
                new com.fasterxml.jackson.databind.ObjectMapper().writeValue(profile.toFile(),fixture.profile(List.of(table),List.of()));
                if(operator.run(true,"export","--config",operator.config.toString(),"--profile",profile.toString(),"--output",archive.toString()).code()!=0)throw new IllegalStateException();
                if(operator.run(true,"preview","--config",operator.config.toString(),"--package",archive.toString(),"--output",preview.toString()).code()!=0)throw new IllegalStateException();
                int result=operator.consoleProcess(launcher,"decide","--config",operator.config.toString(),"--package",archive.toString(),"--preview",preview.toString(),"--interactive","true","--revision","1","--output",plan.toString());
                if(result!=0)throw new IllegalStateException();
                if(args[1].equals("cancel")){if(Files.exists(plan))throw new IllegalStateException();}
                else {
                    if(!Files.exists(plan))throw new IllegalStateException();
                    try(var keys=new Pkcs12KeyProvider(operator.operatorStore,operator.password.toCharArray());var document=new OperatorDocumentStore().open(plan,OperatorDocumentStore.Kind.PLAN,keys,1_048_576);var input=document.openStream()) {
                        var stored=new PlanDocumentCodec().read(input,1_048_576);
                        if(stored.decisions().rows().size()!=1||stored.decisions().rows().getFirst().action()!=DecisionAction.INSERT_PRESERVE)throw new IllegalStateException();
                    }
                }
                try(var statement=fixture.connection().createStatement();var rows=statement.executeQuery("SELECT COUNT(*) FROM "+fixture.qualified(fixture.table("_KT")))){if(!rows.next()||rows.getInt(1)!=0)throw new IllegalStateException();}
                if(Files.exists(operator.workspace))throw new IllegalStateException();
            }
            System.out.println("CONSOLE_ACCEPTANCE_OK");
        }catch(Throwable failure){System.err.println("CONSOLE_ACCEPTANCE_FAILED");System.exit(2);}
    }
}
