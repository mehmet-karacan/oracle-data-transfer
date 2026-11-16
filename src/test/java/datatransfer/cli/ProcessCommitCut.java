package datatransfer.cli;

import com.sun.jdi.*;
import com.sun.jdi.connect.*;
import com.sun.jdi.event.*;
import com.sun.jdi.request.*;
import java.io.IOException;
import java.util.*;
import java.util.concurrent.TimeUnit;

/**
 * Oracle Data Transfer kabul sürecini Windows paylaşımlı bellek JDI bağlantısıyla commit sınırında yakalar.
 * TCP dinlemez, değişken değeri okumaz ve ürün kodunu değiştirmez. Yalnız verilen kendi sürecini fiziksel sonlandırır.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
final class ProcessCommitCut implements AutoCloseable {
    private static final String DRIVER="oracle.jdbc.driver.PhysicalConnection";
    private final ListeningConnector connector;private final Map<String,Connector.Argument> arguments;private final String address;
    private boolean listening=true;private VirtualMachine vm;private Process process;private BreakpointRequest breakpoint;private MethodExitRequest exits;
    private ProcessCommitCut(ListeningConnector connector,Map<String,Connector.Argument> arguments,String address){this.connector=connector;this.arguments=arguments;this.address=address;}
    /** Windows üzerindeki tek test için rastgele isimli yerel paylaşımlı bellek dinleyicisi açar. */
    static ProcessCommitCut listen()throws Exception {
        var connector=Bootstrap.virtualMachineManager().listeningConnectors().stream().filter(item->item.name().equals("com.sun.jdi.SharedMemoryListen")).findFirst()
            .orElseThrow(()->new IOException("Fiziksel kabul için Windows JDI paylaşımlı bellek desteği gerekli."));
        var arguments=connector.defaultArguments();arguments.get("name").setValue("ODT_CUT_"+UUID.randomUUID().toString().replace("-",""));arguments.get("timeout").setValue("15000");
        return new ProcessCommitCut(connector,arguments,connector.startListening(arguments));
    }
    /** Yalnız bu teste ait alt sürecin bağlanacağı yerel adı verir. */
    String address(){return address;}
    /** Sonuç noktasında bütün Java thread'leri askıdayken işletim sistemi üzerinden zorla sonlandırır. */
    void killAt(Process process,Boundary boundary)throws Exception {
        this.process=Objects.requireNonNull(process);Objects.requireNonNull(boundary);vm=connector.accept(arguments);stopListening();
        var prepare=vm.eventRequestManager().createClassPrepareRequest();prepare.addClassFilter(DRIVER);prepare.setSuspendPolicy(EventRequest.SUSPEND_ALL);prepare.enable();
        for(var type:vm.classesByName(DRIVER))install(type);
        long deadline=System.nanoTime()+TimeUnit.MINUTES.toNanos(2);
        while(System.nanoTime()<deadline) {
            if(!process.isAlive())throw new IOException("Kesinti sınırından önce test süreci kapandı.");
            var events=vm.eventQueue().remove(1000);if(events==null)continue;
            for(var event:events) {
                if(event instanceof ClassPrepareEvent loaded)install(loaded.referenceType());
                else if(event instanceof BreakpointEvent reached&&reached.request().equals(breakpoint)&&fromEngine(reached.thread())) {
                    if(boundary==Boundary.BEFORE_SEND){terminate();return;}
                    breakpoint.disable();exits=vm.eventRequestManager().createMethodExitRequest();exits.addClassFilter(DRIVER);exits.addThreadFilter(reached.thread());exits.setSuspendPolicy(EventRequest.SUSPEND_ALL);exits.enable();
                }else if(event instanceof MethodExitEvent returned&&returned.request().equals(exits)&&returned.method().name().equals("commit")&&returned.method().signature().equals("()V")) {
                    if(!fromEngine(returned.thread()))throw new IOException("Commit dönüşü beklenen ürün çağrısına bağlı değil.");terminate();return;
                }else if(event instanceof VMDeathEvent||event instanceof VMDisconnectEvent)throw new IOException("Kesinti sınırından önce test VM bağlantısı bitti.");
            }
            events.resume();
        }
        throw new IOException("Fiziksel commit sınırı kabul süresinde gözlenmedi.");
    }
    private void install(ReferenceType type)throws IOException {
        if(breakpoint!=null)return;var methods=type.methodsByName("commit","()V");
        if(methods.size()!=1||methods.getFirst().isAbstract()||methods.getFirst().isNative()||methods.getFirst().location()==null)throw new IOException("Doğrulanmış JDBC commit sınırı bulunamadı.");
        breakpoint=vm.eventRequestManager().createBreakpointRequest(methods.getFirst().location());breakpoint.setSuspendPolicy(EventRequest.SUSPEND_ALL);breakpoint.enable();
    }
    private static boolean fromEngine(ThreadReference thread)throws IncompatibleThreadStateException {
        for(var frame:thread.frames())if(frame.location().declaringType().name().equals("datatransfer.execution.ApplyEngine")&&frame.location().method().name().equals("apply"))return true;return false;
    }
    private void terminate()throws IOException,InterruptedException {
        process.destroyForcibly();if(!process.waitFor(15,TimeUnit.SECONDS))throw new IOException("Kabul süreci fiziksel olarak sonlandırılamadı.");
    }
    private void stopListening()throws Exception {if(listening){connector.stopListening(arguments);listening=false;}}
    /** Başarısız kabulde bile askıdaki ürünü serbest bırakmadan önce kendi sürecini kapatır. */
    @Override public void close()throws Exception {
        try{if(process!=null&&process.isAlive())terminate();}
        finally{try{if(vm!=null)try{vm.dispose();}catch(VMDisconnectedException ignored){}}finally{stopListening();}}
    }
    /**
     * COMMIT gönderilmeden önceki girişi ve normal JDBC dönüşünden sonraki noktayı ayırır.
     * Date: 2026-11-16
     * @author Mehmet KARACAN
     */
    enum Boundary {BEFORE_SEND,AFTER_REPLY}
}
