package datatransfer.cli;

import com.sun.jdi.*;
import com.sun.jdi.connect.*;
import com.sun.jdi.event.*;
import com.sun.jdi.request.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Oracle Data Transfer test sürecini commit girişinde yerel JDI paylaşımlı bellekle durdurur.
 * Ağ aracı kurulduktan sonra süreci devam ettirir. Değişken okumaz ve TCP debug portu açmaz.
 * Yalnız başarısız test temizliğinde kendisine verilen alt süreci zorla kapatır.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
final class CommitEntryPause implements AutoCloseable {
    private static final String DRIVER="oracle.jdbc.driver.PhysicalConnection";
    private final ListeningConnector connector;
    private final Map<String,Connector.Argument> arguments;
    private final String address;
    private boolean listening=true;
    private VirtualMachine vm;
    private Process process;
    private BreakpointRequest breakpoint;
    private CommitEntryPause(ListeningConnector connector,Map<String,Connector.Argument> arguments,String address){this.connector=connector;this.arguments=arguments;this.address=address;}
    /** Tek ürün alt süreci için rastgele yerel debugger adı üretir. */
    static CommitEntryPause listen()throws Exception {
        var connector=Bootstrap.virtualMachineManager().listeningConnectors().stream().filter(item->item.name().equals("com.sun.jdi.SharedMemoryListen")).findFirst().orElseThrow(()->new IOException("Windows JDI paylaşımlı bellek desteği gerekli."));
        var arguments=connector.defaultArguments();arguments.get("name").setValue("ODT_CUT_"+UUID.randomUUID().toString().replace("-",""));arguments.get("timeout").setValue("15000");
        return new CommitEntryPause(connector,arguments,connector.startListening(arguments));
    }
    String address(){return address;}
    /** Gerçek JDBC commit girişinde bütün thread'ler askıdayken ağ kapısını kurar ve ürünü serbest bırakır. */
    void resumeAtCommit(Process process,Runnable arm)throws Exception {
        this.process=Objects.requireNonNull(process);Objects.requireNonNull(arm);vm=connector.accept(arguments);stopListening();
        var prepare=vm.eventRequestManager().createClassPrepareRequest();prepare.addClassFilter(DRIVER);prepare.setSuspendPolicy(EventRequest.SUSPEND_ALL);prepare.enable();for(var type:vm.classesByName(DRIVER))install(type);
        long deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(2);
        while(System.nanoTime()<deadline) {
            if(!process.isAlive())throw new IOException("Ağ kesintisi sınırından önce test süreci kapandı.");
            var events=vm.eventQueue().remove(1000);if(events==null)continue;
            for(var event:events) {
                if(event instanceof ClassPrepareEvent loaded)install(loaded.referenceType());
                else if(event instanceof BreakpointEvent reached&&reached.request().equals(breakpoint)&&fromEngine(reached.thread())) {
                    arm.run();breakpoint.disable();prepare.disable();events.resume();vm.dispose();vm=null;return;
                }else if(event instanceof VMDeathEvent||event instanceof VMDisconnectEvent)throw new IOException("Ağ kesintisi sınırından önce test VM bağlantısı bitti.");
            }
            events.resume();
        }
        throw new IOException("Gerçek commit girişi kabul süresinde gözlenmedi.");
    }
    private void install(ReferenceType type)throws IOException {
        if(breakpoint!=null)return;var methods=type.methodsByName("commit","()V");if(methods.size()!=1||methods.getFirst().isAbstract()||methods.getFirst().isNative()||methods.getFirst().location()==null)throw new IOException("Doğrulanmış JDBC commit sınırı bulunamadı.");
        breakpoint=vm.eventRequestManager().createBreakpointRequest(methods.getFirst().location());breakpoint.setSuspendPolicy(EventRequest.SUSPEND_ALL);breakpoint.enable();
    }
    private static boolean fromEngine(ThreadReference thread)throws IncompatibleThreadStateException {for(var frame:thread.frames())if(frame.location().declaringType().name().equals("datatransfer.execution.ApplyEngine")&&frame.location().method().name().equals("apply"))return true;return false;}
    private void stopListening()throws Exception {if(listening){connector.stopListening(arguments);listening=false;}}
    /** Hatalı kabulde debugger ayırmadan önce yalnız kendi alt sürecini sonlandırır. */
    @Override public void close()throws Exception {
        try{if(process!=null&&process.isAlive()){process.destroyForcibly();if(!process.waitFor(15,TimeUnit.SECONDS))throw new IOException("Test süreci kapanmadı.");}}
        finally{try{if(vm!=null)try{vm.dispose();}catch(VMDisconnectedException ignored){}}finally{stopListening();}}
    }
}
