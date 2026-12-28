import org.redisson.Redisson;
import org.redisson.config.Config;
import java.util.stream.IntStream;
class Fill {
 public static void main(String[] args) {
 Config c=new Config();
 c.useSingleServer().setAddress("redis://127.0.0.1:16379").setDatabase(1);
 var client=Redisson.create(c);
 try {
 var bf=client.<String>getBloomFilter("shortUriCreateCachePenetrationBloomFilter");
 bf.tryInit(100000L,0.001);
 IntStream.range(0,100000).parallel().forEach(i->bf.add("127.0.0.1:18001/"+(i<100?String.format("Bench%03d",i+1):("S"+i))));
 System.out.println("EST="+bf.count());
 }finally{client.shutdown();}
 }
}
