package datatransfer.cli;

import java.io.IOException;
import java.net.*;
import java.time.Duration;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/**
 * Oracle Data Transfer kabulünde tek TCP bağlantısını yalnız yerel operatör portundan geçirir.
 * İçeriği çözmez veya loglamaz. İstenen anda sunucu yanıtını bekletir ve yalnız kendi soketlerini kapatır.
 * Java aktarım tamponu yön başına 8 KiB olur. Sunucu ve istemci ayarları değiştirilmez.
 * Date: 2026-11-16
 * @author Mehmet KARACAN
 */
final class CommitReplyProxy implements AutoCloseable {
    private final ServerSocket listener;
    private final ExecutorService workers=Executors.newVirtualThreadPerTaskExecutor();
    private final Object gate=new Object();
    private final CountDownLatch held=new CountDownLatch(1);
    private final AtomicInteger connections=new AtomicInteger(),heldBytes=new AtomicInteger();
    private final AtomicReference<String> failure=new AtomicReference<>();
    private volatile Socket client,server;
    private volatile boolean connected,closed;
    private boolean hold;

    private CommitReplyProxy(String host,int port)throws IOException {
        listener=new ServerSocket();listener.bind(new InetSocketAddress(InetAddress.getByName("127.0.0.1"),0),1);
        workers.submit(()->acceptOne(host,port));
    }
    /** Yalnız bir fixture istemcisi için geçici loopback portu açar. */
    static CommitReplyProxy open(String host,int port)throws IOException {return new CommitReplyProxy(host,port);}
    int port(){return listener.getLocalPort();}
    int connections(){return connections.get();}
    int heldBytes(){return heldBytes.get();}
    /** Commit gönderilmeden önce, JDI ile askıdaki ürünün sonraki sunucu yanıtını bekletir. */
    void holdReplies() {
        synchronized(gate) {
            if(closed||hold||!connected||connections.get()!=1||failure.get()!=null)throw new IllegalStateException("Commit yanıtı için tek sağlıklı aracı bağlantısı yok.");
            hold=true;
        }
    }
    /** İçeriğini okumadan sonraki gerçek sunucu baytlarının tutulduğunu bekler. */
    void awaitHeld(Duration timeout)throws IOException,InterruptedException {
        if(!held.await(timeout.toMillis(),TimeUnit.MILLISECONDS))throw new IOException("Commit yanıtı aracıda gözlenmedi. Aşama: "+(failure.get()==null?"WAIT_REPLY":failure.get()));
    }
    /** Bekletilen baytları iletmeden yalnız bu testin iki bağlantı ucunu kapatır. */
    void disconnect() {
        synchronized(gate){closed=true;gate.notifyAll();}
        closeSocket(client);closeSocket(server);try{listener.close();}catch(IOException ignored){}
    }
    private void acceptOne(String host,int port) {
        try {
            var accepted=listener.accept();
            synchronized(gate){if(closed){accepted.close();return;}client=accepted;connections.incrementAndGet();server=new Socket();}
            server.connect(new InetSocketAddress(host,port),10000);client.setTcpNoDelay(true);server.setTcpNoDelay(true);
            synchronized(gate){if(closed)return;connected=true;}
            listener.close();var fromClient=client;var fromServer=server;
            workers.submit(()->pump(fromClient,fromServer,false));pump(fromServer,fromClient,true);
        }catch(IOException|RuntimeException error){if(!closed)failure.compareAndSet(null,"ACCEPT_OR_CONNECT");}
        finally{disconnect();}
    }
    private void pump(Socket source,Socket destination,boolean reply) {
        byte[] buffer=new byte[8192];
        try {
            var input=source.getInputStream();var output=destination.getOutputStream();int count;
            while((count=input.read(buffer))!=-1) {
                if(reply) {
                    synchronized(gate) {
                        if(closed)return;
                        if(hold){heldBytes.compareAndSet(0,count);held.countDown();while(!closed)gate.wait();return;}
                        output.write(buffer,0,count);
                    }
                }else {if(closed)return;output.write(buffer,0,count);}
            }
        }catch(IOException|RuntimeException error){if(!closed)failure.compareAndSet(null,reply?"SERVER_READ_OR_WRITE":"CLIENT_READ_OR_WRITE");}
        catch(InterruptedException error){Thread.currentThread().interrupt();if(!closed)failure.compareAndSet(null,"INTERRUPTED");}
        finally{disconnect();}
    }
    private static void closeSocket(Socket socket){if(socket!=null)try{socket.close();}catch(IOException ignored){}}
    /** Hata yolunda da kendi bağlantılarını kapatır ve aktarım thread'lerinin bitmesini sınırlar. */
    @Override public void close()throws IOException,InterruptedException {
        disconnect();workers.shutdownNow();if(!workers.awaitTermination(5,TimeUnit.SECONDS))throw new IOException("Test aracı thread'leri kapanmadı.");
    }
}
