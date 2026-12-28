import com.sun.net.httpserver.*;
import java.net.*;
import java.util.concurrent.*;
class Geo {
 public static void main(String[] args)throws Exception{
 var s=HttpServer.create(new InetSocketAddress("127.0.0.1",19090),128);
 var b="{\"infocode\":\"10000\",\"province\":\"浙江省\",\"city\":\"杭州市\",\"adcode\":\"330100\"}".getBytes("UTF-8");
 s.createContext("/mock/ip",e->{e.sendResponseHeaders(200,b.length);e.getResponseBody().write(b);e.close();});
 s.setExecutor(Executors.newFixedThreadPool(12)); s.start();
 }
}
