package bench;
import java.util.*;
import java.io.*;
import java.nio.file.*;
import java.lang.reflect.*;
import java.util.concurrent.atomic.*;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.network.*;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.*;
import net.minecraft.network.syncher.EntityDataAccessor;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.phys.Vec3;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import io.netty.channel.*;
import io.netty.buffer.*;
import ttv.migami.jeg.init.ModEntities;
import ttv.migami.jeg.vehicle.entity.base.VehicleEntity;
import ttv.migami.jeg.entity.BulletEntity;
import ttv.migami.jeg.vehicle.util.VehicleWeaponStats;
import ttv.migami.jeg.Reference;
public class Probe implements ModInitializer {
 final boolean mixed=Boolean.getBoolean("bench.mixed");
 final int[] kinds={0,1,2,3,4,5,2,3};
 final double[][] offsets={{.38,2.1,-6.15},{7,2.4,-.8},{1.3089,.6268,.1476},{.7587,.3819,.603},{0,.4375,-3.0663},{0,1.6069,-.0484}};
 final long[] start=new long[901];
 final long[] cpu=new long[901];
 final java.lang.management.ThreadMXBean threads=java.lang.management.ManagementFactory.getThreadMXBean();
 int kind(int i){return mixed?kinds[i%8]:i%2;}
 int tick=-1,stage=-1,hits,bursts;
 ArrayList<VehicleEntity> fleet=new ArrayList<>();
 Set<Integer> ids=new HashSet<>();
 AtomicLong bytes=new AtomicLong(),packets=new AtomicLong(),updates=new AtomicLong(),fail=new AtomicLong(),meta=new AtomicLong();
 EntityDataAccessor<Float> hp;
 Method fuse;
 PrintWriter csv;
 static Object field(Class<?> c,Object o,String k)throws Exception{Field f=c.getDeclaredField(k);f.setAccessible(true);return f.get(o);}
 public void onInitialize(){
  ServerTickEvents.START_SERVER_TICK.register(s->{
   if(tick>=-1&&tick<900){
    start[tick+1]=System.currentTimeMillis();
    cpu[tick+1]=threads.getCurrentThreadCpuTime();
   }
  });
  ServerTickEvents.END_SERVER_TICK.register(s->{try{step(s);}catch(Throwable e){e.printStackTrace();tick=9999;try{Files.writeString(Path.of("error"),e.toString());}catch(Exception ignored){}}});}
 void step(MinecraftServer s)throws Exception{
  if(tick>899||s.getPlayerList().getPlayers().isEmpty())return;
  if(tick<0&&!Files.exists(Path.of("begin")))return;
  var l=s.overworld();var p=s.getPlayerList().getPlayers().getFirst();
  tick++;
  if(tick==0){
   hp=(EntityDataAccessor<Float>)field(VehicleEntity.class,null,"DATA_HEALTH");
   try{stage=((EntityDataAccessor<?>)field(VehicleEntity.class,null,"DATA_PART_STAGES")).id();fuse=BulletEntity.class.getMethod("setAirburstAfter",int.class);}catch(NoSuchFieldException e){}
   var connection=(Connection)field(ServerCommonPacketListenerImpl.class,p.connection,"connection");
   var ch=(Channel)field(Connection.class,connection,"channel");
   var codec=GameProtocols.CLIENTBOUND_TEMPLATE.bind(RegistryFriendlyByteBuf.decorator(s.registryAccess())).codec();
   ch.pipeline().addLast("probe",new ChannelOutboundHandlerAdapter(){
    public void write(ChannelHandlerContext c,Object msg,ChannelPromise promise)throws Exception{
     if(msg instanceof Packet packet){
      ByteBuf b=Unpooled.buffer();
      try{codec.encode(b,packet);packets.incrementAndGet();bytes.addAndGet(b.readableBytes());
       if(packet instanceof ClientboundSetEntityDataPacket m && ids.contains(m.id())){
        meta.addAndGet(b.readableBytes());
        for(var v:m.packedItems())if(v.id()==stage)updates.incrementAndGet();
       }
      }catch(Exception e){if(fail.incrementAndGet()==1)e.printStackTrace();}finally{b.release();}
     }
     c.write(msg,promise);
    }
   });
   csv=new PrintWriter("ticks.csv");
   csv.println("tick,ms,packets,bytes,fleetMetadataBytes,stages,failed,hits,bursts,startMs,endMs,serverCpuMs,broken");
   for(int i=0;i<32;i++){
    int x=(i%8)*17-59,z=(i/8)*20-30;
    for(int dx=-3;dx<=3;dx++)for(int dz=-3;dz<=3;dz++)l.setBlock(new BlockPos(x+dx,179,z+dz),Blocks.STONE.defaultBlockState(),2);
    var type=switch(kind(i)){
     case 0 -> ModEntities.AH6.get();
     case 1 -> ModEntities.A10.get();
     case 2 -> ModEntities.YX100.get();
     case 3 -> ModEntities.PICKUP.get();
     case 4 -> ModEntities.SPEEDBOAT.get();
     default -> ModEntities.SENTRY.get();
    };
    VehicleEntity v=type.create(l,EntitySpawnReason.COMMAND);
    v.snapTo(x+.5,181,z+.5,0F,0F);l.addFreshEntity(v);ids.add(v.getId());fleet.add(v);
   }
  }
  if(tick==200)Files.writeString(Path.of("ready"),"warm");
  if(tick>=240&&tick<840){
   for(int j=0;j<2;j++){
    int i=((tick-240)*2+j)%32;
    var v=fleet.get(i);
    if(!v.isAlive()||v.isWrecked())throw new IllegalStateException("lost "+i);
    if(v.vehicleHealth()<.55*v.maxVehicleHealth())v.getEntityData().set(hp,v.maxVehicleHealth());
    double[] o=offsets[kind(i)];
    Vec3 at=v.position().add(v.vehiclePoseOffset(o[0],o[1],o[2],1F));
    if((tick-240)%64<16){
     var b=new BulletEntity(l,p,VehicleWeaponStats.get(Reference.id("vehicle_hpj11_ciws")),new Vec3(0,0,1),3F);
     if(fuse!=null)fuse.invoke(b,1);
     b.setPos(at);
     if(v.hurtServer(l,l.damageSources().thrown(b,p),3F))bursts++;
    }else if(v.hurtServer(l,new DamageSource(l.damageSources().generic().typeHolder(),at),3F))hits++;
   }
  }
  int broken=0;
  for(int i=0;i<fleet.size();i++)if(fleet.get(i).brokenPartMask()!=0)broken|=1<<i;
  csv.println(tick+","+s.getTickTimesNanos()[Math.floorMod(s.getTickCount()-1,100)]/1e6+","+packets+","+bytes+","+meta+","+updates+","+fail+","+hits+ ","+bursts+","+start[tick]+","+System.currentTimeMillis()+","+(threads.getCurrentThreadCpuTime()-cpu[tick])/1e6+","+broken);
  if(tick%20==0)csv.flush();
  if(tick==900){csv.close();Files.writeString(Path.of("done"),"stage="+stage+" tracked="+fleet.size()+" changed="+updates);}
 }
}
