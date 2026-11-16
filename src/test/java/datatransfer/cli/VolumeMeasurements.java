package datatransfer.cli;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.lang.management.ManagementFactory;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Oracle Data Transfer hacim testlerinin sürelerini ve örneklenen Java heap kullanımını kaydeder.
 * 25 ms aralıklı ölçüm işletim sistemi belleği veya kesintisiz tepe ölçümü değildir.
 * Date: 2026-11-14
 * @author Mehmet KARACAN
 */
final class VolumeMeasurements implements AutoCloseable {
    final Map<String,Object> report=new LinkedHashMap<>();
    private final Map<String,Long> stages=new LinkedHashMap<>();
    private final AtomicLong peak=new AtomicLong();
    private final Thread sampler;
    private final String scenario;
    VolumeMeasurements(String scenario) {
        this.scenario=scenario;report.put("scenario",scenario);
        report.put("heapLimitBytes",Runtime.getRuntime().maxMemory());
        report.put("jvmVersion",System.getProperty("java.runtime.version"));report.put("passed",false);
        sampler=Thread.startVirtualThread(()->{
            try {
                while(!Thread.currentThread().isInterrupted()) {
                    peak.accumulateAndGet(ManagementFactory.getMemoryMXBean().getHeapMemoryUsage().getUsed(),Math::max);
                    Thread.sleep(25);
                }
            }catch(InterruptedException stopped){Thread.currentThread().interrupt();}
        });
    }
    long start(String name){System.out.println("VOLUME_STAGE_START="+name);return System.nanoTime();}
    void end(String name,long started){long millis=(System.nanoTime()-started)/1_000_000;stages.put(name,millis);System.out.println("VOLUME_STAGE_END="+name+" elapsedMillis="+millis);}
    @Override public void close()throws Exception {
        sampler.interrupt();sampler.join();report.put("sampledPeakHeapBytes",peak.get());report.put("stagesMillis",stages);
        Path folder=Path.of("target","volume-reports");Files.createDirectories(folder);
        Path output=folder.resolve(scenario+"-"+UUID.randomUUID()+".json");
        new ObjectMapper().writerWithDefaultPrettyPrinter().writeValue(output.toFile(),report);
        System.out.println("VOLUME_REPORT="+output.toAbsolutePath());
    }
}
