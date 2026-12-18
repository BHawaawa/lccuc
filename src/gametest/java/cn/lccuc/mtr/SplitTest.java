package cn.lccuc.mtr;

import net.minecraft.test.TestContext;
import org.mtr.core.data.*;
import org.mtr.core.simulation.Simulator;
import org.mtr.core.tool.Angle;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.ObjectArrayList;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.Object2ObjectAVLTreeMap;
import java.nio.file.Files;
import java.util.*;
import static cn.lccuc.mtr.MtrAccess.*;
import static cn.lccuc.mtr.SplitRun.*;
import static org.mtr.core.data.TransportMode.TRAIN;

final class SplitTest {
    static void verify(TestContext ctx) throws Exception {
        verify(ctx,false); verify(ctx,true);
    }
    static void verify(TestContext ctx,boolean join) throws Exception {
        Simulator sim = new Simulator("split",new String[]{"split"},Files.createTempDirectory("split-test"),false);
        Depot depot = new Depot(TRAIN,sim);
        depot.setCorners(new Position(-10,55,-10),new Position(70,75,10));
        sim.depots.add(depot);
        Siding s = new Siding(pos(0),pos(1),64,TRAIN,sim);
        s.setMaxVehicles(1);
        s.setAcceleration(0.000004); s.setDeceleration(0.000004);
        ObjectArrayList<VehicleCar> cars = new ObjectArrayList<>();
        for(int i=0;i<8;i++) cars.add(new VehicleCar("test"+i,6,3,-2,2,0,0));
        s.setVehicleCars(cars);
        sim.sidings.add(s);
        List<Platform> platforms = new ArrayList<>();
        for(int i=0;i<=10;i++) {
            Position a=pos(i), b=pos(i+1);
            var styles=new ObjectArrayList<String>();
            if(i==0) sim.rails.add(Rail.newSidingRail(a,Angle.E,b,Angle.W,Rail.Shape.QUADRATIC,0,styles,TRAIN));
            else if(i==10) sim.rails.add(Rail.newTurnBackRail(a,Angle.E,b,Angle.W,Rail.Shape.QUADRATIC,0,styles,TRAIN));
            else if(i%2==0) {
                sim.rails.add(Rail.newPlatformRail(a,Angle.E,b,Angle.W,Rail.Shape.QUADRATIC,0,styles,TRAIN));
                Platform p=new Platform(a,b,TRAIN,sim); p.setDwellTime(10000); platforms.add(p); sim.platforms.add(p);
            } else sim.rails.add(Rail.newRail(a,Angle.E,b,Angle.W,Rail.Shape.QUADRATIC,0,styles,60,60,false,false,true,false,true,TRAIN));
        }
        Route a=route(sim,platforms,0,1,2,3), b=route(sim,platforms,0,1,3), c=route(sim,platforms,2,1,0), d=route(sim,platforms,1,0);
        depot.getRouteIds().add(b.getId());
        sim.sync();
        ctx.assertTrue(s.area==depot,"siding area");
        SplitService.edit(sim,s.getId(),true,null,"1-4","5-8");
        SplitService.edit(sim,depot.getId(),false,new SplitPlan(true,join,a.getId(),b.getId(),c.getId(),d.getId(),false),null,null);
        ctx.assertTrue(depot.getRouteIds().getLong(0)==b.getId() && depot.routes.get(0)==a,"normal cache must survive");
        for(int i=0;i<1000 && vehicles(s).isEmpty();i++) { depot.tick(); s.tick(); s.simulateTrain(50,null); }
        var run=(SplitRun)SplitService.state(s).lccuc$runtime();
        ctx.assertTrue(!vehicles(s).isEmpty(),"path build "+depot.getLastGeneratedStatus()+" "+run.error);
        Vehicle v=vehicles(s).iterator().next();
        PathData stop=v.vehicleExtraData.immutablePath.stream().filter(t -> t.getSavedRailBaseId()==platforms.get(1).getId()).findFirst().orElseThrow();
        set(v,"railProgress",stop.getEndDistance()); set(v,"departureIndex",0L); set(v,"elapsedDwellTime",6000L);
        // The fixture dispatches one train by hand. No timetable slots should fire again during replay.
        set(sim,"lastMillis",sim.getCurrentMillis());
        ((List<Long>)get(s,"departures")).add(sim.getCurrentMillis());
        call(v.vehicleExtraData,"openDoors");
        for (int i=0;i<84;i++) s.simulateTrain(50,null);
        ctx.assertTrue(vehicles(s).size()==1 && speed(v)==0,"door interlock");
        for(int i=0;i<20 && vehicles(s).size()==1;i++) s.simulateTrain(50,null);
        ctx.assertTrue(vehicles(s).size()==2 && speed(v)>0,"two independent vehicles");
        Vehicle rear=vehicles(s).stream().filter(t->t!=v).findFirst().orElseThrow();
        ctx.assertTrue(rear.vehicleExtraData.immutableVehicleCars.size()==4 && v.vehicleExtraData.immutableVehicleCars.size()==4 && closed(v) && closed(rear),"4+4 closed");
        ctx.assertTrue(v.getId()!=rear.getId() && (boolean)call(v.vehicleExtraData,"checkForUpdate"),"publish shortened train without riders");
        for (Vehicle half : List.of(v,rear)) {
            var update=new org.mtr.core.operation.VehicleUpdate(half,half.vehicleExtraData.copy(0));
            var decoded=new org.mtr.core.operation.VehicleUpdate(new org.mtr.core.serializer.JsonReader(org.mtr.core.tool.Utilities.getJsonObjectFromData(update)));
            Part marker=part(decoded.getVehicle());
            ctx.assertTrue(marker!=null && marker.pair==v.getId() && marker.rear==(half==rear)
                    && decoded.getVehicleExtraData().immutableVehicleCars.size()==4,"split visibility marker and car count on wire");
        }
        var frames=new ObjectArrayList<Object2ObjectAVLTreeMap<Position,Object2ObjectAVLTreeMap<Position,VehiclePosition>>>();
        frames.add(new Object2ObjectAVLTreeMap<>()); frames.add(new Object2ObjectAVLTreeMap<>());
        int index=org.mtr.core.tool.Utilities.getIndexFromConditionalList(rear.vehicleExtraData.immutablePath,progress(rear));
        double start=progress(v), length=v.vehicleExtraData.getTotalVehicleLength();
        long base=(long)get(rear,"sidingDepartureTime");
        ctx.assertTrue(hold(rear,frames,index,50) && speed(rear)==0,"front still on platform even with empty track map");
        double boundary=progress(rear)+200+TRAIN.stoppingSpace+length;
        for (double gap : new double[]{-1,0,1}) {
            set(v,"railProgress",boundary+gap);
            frames.get(0).clear(); v.initVehiclePositions(frames.get(0));
            ctx.assertTrue(openAhead(rear,index,frames)==(gap>0),"strict MTR clearance at "+(200+gap));
        }
        frames.get(0).clear();
        if (join) {
            set(v,"railProgress",start);
            for(int i=0;i<1200 && speed(rear)==0;i++) {
                frames.get(1).clear();
                s.simulateTrain(50,frames);
                if (i==400) ctx.assertTrue(speed(rear)==0 && part(rear).platformCleared,"occupied beyond 20 seconds");
            }
            ctx.assertTrue(part(rear).heldMillis>20000,"wait for clear track");
        } else {
            call(v,"setNextStoppingIndex");
            s.simulateTrain(50,frames);
            ctx.assertTrue(part(rear).heldMillis<20000,"early release");
        }
        ctx.assertTrue(speed(rear)>0 && (long)get(rear,"sidingDepartureTime")==base+part(rear).heldMillis,"release and actual wait");
        // This fixture advances vehicles directly while the simulator clock remains fixed.
        s.setEarlyVehicleIncreaseDwellTime(false);
        ((Siding)get(rear,"siding")).setEarlyVehicleIncreaseDwellTime(false);
        boolean combined=false;
        for(int i=0;i<12000 && (vehicles(s).contains(v)||vehicles(s).contains(rear));i++) {
            s.simulateTrain(50,null);
            if (part(v).joined) {
                combined=true;
                ctx.assertTrue(v.vehicleExtraData.immutableVehicleCars.size()==8 && !vehicles(s).contains(rear),"joined consist");
            }
        }
        ctx.assertTrue(combined==join && !vehicles(s).contains(v) && !vehicles(s).contains(rear),"return join="+join+" a="+progress(v)+" b="+progress(rear)+" closed="+closed(v)+closed(rear)+" rev="+v.getReversed()+rear.getReversed()+" speed="+speed(v)+"/"+speed(rear));
        SplitService.edit(sim,depot.getId(),false,SplitPlan.NORMAL,null,null);
        ctx.assertTrue(depot.routes.get(0)==b,"restore normal route");
    }
    static Position pos(int i){return new Position(i*64,64,0);}
    static Route route(Simulator sim,List<Platform> platforms,int... order){
        Route route=new Route(TRAIN,sim);
        for(int i:order) route.getRoutePlatforms().add(new RoutePlatformData(platforms.get(i).getId()));
        sim.routes.add(route); return route;
    }
}

