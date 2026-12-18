package cn.lccuc.mtr;

import org.mtr.core.data.*;
import org.mtr.core.simulation.Simulator;
import org.mtr.libraries.it.unimi.dsi.fastutil.objects.*;
import org.mtr.libraries.it.unimi.dsi.fastutil.longs.Long2LongAVLTreeMap;
import java.util.*;
import static cn.lccuc.mtr.MtrAccess.*;
import static cn.lccuc.mtr.SplitService.*;

/** One simulation per siding. The rear set shares the dispatch slot but has its own MTR vehicle and path. */
@SuppressWarnings("unchecked")
public final class SplitRun {
    public interface Member {
        Part lccuc$part();
        void lccuc$part(Part part);
    }
    public static final class Part {
        long pair, heldMillis, adjustment;
        boolean rear, departed, joined, platformCleared;
        transient SplitRun run;
    }
    public static void save(Object v,Object writer) {
        if (v instanceof Member m && m.lccuc$part()!=null) ((org.mtr.core.serializer.WriterBase)writer).writeString("lccucPart",JSON.toJson(m.lccuc$part()));
    }
    public static void restore(Object v,Object reader) {
        String value = ((org.mtr.core.serializer.ReaderBase)reader).getString("lccucPart","");
        if (!value.isEmpty()) attach(v,JSON.fromJson(value,Part.class));
    }
    static Part part(Object v) { return ((Member)v).lccuc$part(); }
    static void attach(Object v, Part p) { ((Member)v).lccuc$part(p); }
    static Collection<Vehicle> vehicles(Siding s) { return (Collection<Vehicle>)get(s,"vehicles"); }
    private final Simulator sim;
    private final Siding home;
    private Siding branch;
    private Stops stops;
    private final List<Vehicle> detached = new ArrayList<>();
    private int cut;
    private boolean ready;
    String error;
    private double splitA, splitB, joinA, joinB, approachA, approachB;
    private long offset;
    private final Long2LongAVLTreeMap rearTimes = new Long2LongAVLTreeMap();

    SplitRun(Siding s) {
        home = s;
        sim = (Simulator)get(s,"data");
        cut = cut(s);
        try {
            SplitPlan plan = plan(s.area);
            stops = validate(sim,s.area,plan);
            branch = branch(sim,s,plan);
        } catch (IllegalArgumentException e) { error = e.getMessage(); }
    }
    static ObjectArrayList<PathData> path(Siding s,String field) { return (ObjectArrayList<PathData>)get(s,field); }
    static VehicleExtraData extra(Siding s,List<VehicleCar> cars) {
        return VehicleExtraData.create(s.area.getId(),s.getId(),s.getRailLength(),new ObjectArrayList<>(cars),
                path(s,"pathSidingToMainRoute"),path(s,"pathMainRoute"),path(s,"pathMainRouteToSiding"),
                (PathData)get(s,"defaultPathData"),false,s.getAcceleration(),s.getDeceleration(),false,s.getMaxManualSpeed(),s.getManualToAutomaticTime());
    }
    private PathData stop(Siding s,long id,double after) {
        for (PathData segment : extra(s,s.getVehicleCars()).immutablePath) {
            if (segment.getSavedRailBaseId() == id && segment.getEndDistance() > after && segment.getDwellTime() > 0) return segment;
        }
        throw new IllegalArgumentException("分离或重联站无有效停车路径，请刷新路线");
    }
    private void prepare() {
        branch.area.tick();
        branch.tick();
        if (branch.area.getLastGeneratedStatus() == Depot.GeneratedStatus.PATH_NOT_FOUND) error = "后车路径创建失败";
        if (branch.area.getLastGeneratedStatus() != Depot.GeneratedStatus.SUCCESSFUL || path(home,"pathMainRoute").isEmpty()) return;
        for (Siding track : List.of(home,branch)) for (String field : List.of("pathSidingToMainRoute","pathMainRoute","pathMainRouteToSiding"))
            if (path(track,field).isEmpty()) return;
        try {
            PathData a = stop(home,stops.split(),0), b = stop(branch,stops.split(),0);
            splitA = a.getEndDistance(); splitB = b.getEndDistance();
            if (a.reversePositions != b.reversePositions) throw new IllegalArgumentException("分离站两车方向不同");
            if (stops.join()!=0) {
                PathData c = stop(home,stops.join(),splitA), d = stop(branch,stops.join(),splitB);
                if (c.reversePositions != d.reversePositions) throw new IllegalArgumentException("重联站两车方向不同");
                joinA = c.getEndDistance(); joinB = d.getEndDistance();
                approachA = previousStop(home,splitA,joinA);
                approachB = previousStop(branch,splitB,joinB);
                offset = Math.round(branch.getTimeAlongRoute(joinB)-branch.getTimeAlongRoute(splitB)
                        - home.getTimeAlongRoute(joinA)+home.getTimeAlongRoute(splitA));
            }
            ready = true;
        } catch (IllegalArgumentException e) { error = e.getMessage(); }
    }
    private double previousStop(Siding track,double split,double join) {
        double result = -1;
        for (PathData segment : extra(track,track.getVehicleCars()).immutablePath) {
            double end = segment.getEndDistance();
            if (end>split && end<join && segment.getDwellTime()>0 && sim.platformIdMap.containsKey(segment.getSavedRailBaseId())) result=end;
        }
        return result;
    }
    static boolean canDrive(Object vehicle) {
        Part p = vehicle instanceof Member m ? m.lccuc$part() : null;
        return p == null || !p.rear;
    }

    static String secondaryDestination(Object vehicle) {
        if (!(vehicle instanceof Member m)) return "";
        Part p = m.lccuc$part();
        if (p == null || p.run == null || p.joined) return "";
        Vehicle other = p.rear ? p.run.leader : p.run.trailer;
        if (other == null || other.vehicleExtraData == null) return "";
        return MtrOptional.string(other.vehicleExtraData, "getThisRouteDestination", "");
    }

    public static boolean before(Object object) {
        Siding s = (Siding)object;
        if (s.area == null || state(s.area).lccuc$config().isEmpty() || !(get(s,"data") instanceof Simulator)) return false;
        if (s.getIsManual()) return true;
        SplitRun run = (SplitRun)state(s).lccuc$runtime();
        if (run == null) {
            if (!plan(s.area).multi()) return false;
            if (cut(s)==0) return true;
            run = new SplitRun(s);
            state(s).lccuc$runtime(run);
        }
        if (run.error != null) return true;
        if (!run.ready) run.prepare();
        if (!run.ready) return true;
        run.detached.clear();
        for (Vehicle v : vehicles(s)) {
            Part p = part(v);
            if (p == null) continue;
            if (p.run != run) run.load(v,p);
            if (p.rear) run.detached.add(v);
            if (!p.joined) { if (p.rear) run.trailer=v; else run.leader=v; }
        }
        vehicles(s).removeAll(run.detached);
        return false;
    }
    private void load(Vehicle v,Part p) {
        p.run = this;
        if (p.joined) return;
        var cars = home.getVehicleCars();
        Siding s = p.rear ? branch : home;
        set(v,"siding",s);
        set(v,"vehicleExtraData",extra(s,p.rear ? cars.subList(cut,cars.size()) : cars.subList(0,cut)));
        call(v,"setNextStoppingIndex");
    }
    public static void after(Object object,long millis,Object positions) {
        Siding s = (Siding)object;
        if (!(state(s).lccuc$runtime() instanceof SplitRun run) || !run.ready) return;
        run.rearTimes.clear();
        for (Vehicle v : run.detached) {
            Part p = part(v);
            if (!p.departed) p.heldMillis += millis;
            v.simulate(millis,(ObjectArrayList)positions,run.rearTimes);
            if (v.getIsOnRoute()) vehicles(s).add(v);
        }
        run.detached.clear();
        for (Vehicle v : List.copyOf(vehicles(s))) {
            Part p = part(v);
            if (p == null) continue;
            if (!v.getIsOnRoute()) vehicles(s).remove(v);
            else if (!p.rear && !p.joined && run.joinA > 0) run.combine(v);
        }
    }
    static boolean closed(Vehicle v) {
        return v.vehicleExtraData.getDoorMultiplier() < 0 && (long)get(v,"doorCooldown") == 0;
    }
    // Called immediately before MTR commits a signal-cleared start, after its door timer has expired.
    public static boolean startup(Object object) {
        Vehicle v = (Vehicle)object;
        Siding s = (Siding)get(v,"siding");
        if (s == null) return false;
        Part p = part(v);
        if (p != null) {
            if (!v.getIsOnRoute()) return true;
            if (p.joined || p.run == null) return false;
            double target = p.rear ? p.run.joinB : p.run.joinA;
            if (target > 0 && Math.abs(progress(v)-target)<0.001) {
                call(v.vehicleExtraData,"closeDoors");
                return true;
            }
            return false;
        }
        if (!(state(s).lccuc$runtime() instanceof SplitRun run) || !run.ready || Math.abs(progress(v)-run.splitA)>0.001) return false;
        if (!closed(v)) { call(v.vehicleExtraData,"closeDoors"); return true; }
        run.split(v);
        return false;
    }
    void split(Vehicle v) {
        VehicleExtraData original = v.vehicleExtraData;
        var cars = original.immutableVehicleCars;
        VehicleExtraData front = extra(home,cars.subList(0,cut));
        VehicleExtraData back = extra(branch,cars.subList(cut,cars.size()));
        Vehicle rear = new Vehicle(back,branch,home.getTransportMode(),sim);
        set(rear,"railProgress",splitB-original.getTotalVehicleLength()+back.getTotalVehicleLength());
        set(rear,"departureIndex",v.getDepartureIndex());
        set(rear,"sidingDepartureTime",(long)get(v,"sidingDepartureTime"));
        set(back,"stoppingPoint",progress(rear));
        Part a = new Part(), b = new Part();
        a.pair = b.pair = v.getId(); a.run = b.run = this;
        a.departed = true; b.rear = true;
        set(rear,"reversed",v.getReversed());
        attach(v,a); attach(rear,b);
        // MTR's update check does not compare car counts. Send the shortened train
        // with the new rear even when no passengers or door changes trigger an update.
        set(front,"hasRidingEntityUpdate",true);
        set(v,"vehicleExtraData",front);
        original.iterateRidingEntities(r -> {
            boolean second = r.getRidingCar() >= cut;
            transfer(r,second ? rear : v,second ? -cut : 0);
        });
        detached.add(rear);
    }
    private void transfer(VehicleRidingEntity r,Vehicle to,int offset) {
        set(r,"ridingCar",r.getRidingCar()+offset);
        ((Collection<VehicleRidingEntity>)get(to.vehicleExtraData,"ridingEntities")).add(r);
        set(to.vehicleExtraData,"hasRidingEntityUpdate",true);
        sim.ride(r.uuid,to.getId());
    }
    // Stop the second set at the free end of the platform even on unsignalled track.
    public static double destination(Object object,double original) {
        Part p = part(object);
        if (p==null || p.run==null || p.joined || p.run.joinA<=0) return original;
        SplitRun run=p.run;
        double target=p.rear ? run.joinB : run.joinA;
        if (Math.abs(target-original)>0.001) return original;
        Vehicle mate = p.rear ? run.leader : run.trailer;
        if (mate==null || part(mate).pair!=p.pair || speed(mate)>0 || Math.abs(progress(mate)-(p.rear ? run.joinA : run.joinB))>0.001) return original;
        return Math.max(progress(object),target-mate.vehicleExtraData.getTotalVehicleLength());
    }
    private Vehicle leader,trailer;
    private static final double MIN_CLEARANCE = 200;
    private Vehicle pairedFront(Part rear) {
        for (Vehicle candidate : vehicles(home)) {
            if (candidate.getId()==rear.pair && candidate.getIsOnRoute()) return candidate;
        }
        return null;
    }
    private static double blockedDistance(Vehicle v,int index,Object positions,double distance,boolean reserve) {
        return (double)call(v,"railBlockedDistance",new Class[]{int.class,double.class,double.class,ObjectArrayList.class,boolean.class,boolean.class},
                index,progress(v),distance,positions,reserve,false);
    }
    static boolean openAhead(Vehicle v,int index,Object positions) {
        if (!(positions instanceof ObjectArrayList<?> frames) || frames.size()<2) return false;
        var path = v.vehicleExtraData.immutablePath;
        if (index<0 || index>=path.size() || path.get(path.size()-1).getEndDistance()-progress(v)<=MIN_CLEARANCE) return false;
        // MTR excludes the far endpoint and adds its own stopping margin. Probe just beyond it without reserving distant signals.
        double blocked = blockedDistance(v,index,positions,MIN_CLEARANCE+0.000001,false);
        return blocked<0 || blocked>MIN_CLEARANCE;
    }
    public static boolean hold(Object object,Object positions,int index,long millis) {
        Part p = part(object);
        if (p == null || p.run == null || p.joined) return false;
        Vehicle v = (Vehicle)object;
        // The second arrival stops short of the platform endpoint. Keep it stationary
        // while the first arrival completes its door cycle, in either arrival order.
        double join = p.rear ? p.run.joinB : p.run.joinA;
        if (join>0 && progress(v)<join && Math.abs(destination(v,join)-progress(v))<0.001) {
            call(v.vehicleExtraData,"closeDoors");
            return true;
        }
        if (p.adjustment>0 && Math.abs(progress(v)-(p.rear ? p.run.approachB : p.run.approachA))<0.001 && (long)get(v,"elapsedDwellTime")>=1000) {
            long delay=Math.min(millis,p.adjustment);
            p.adjustment-=delay;
            set(v,"sidingDepartureTime",(long)get(v,"sidingDepartureTime")+delay);
            return true;
        }
        if (!p.rear || p.departed) return false;
        Vehicle front = p.run.pairedFront(p);
        if (front!=null && progress(front)-front.vehicleExtraData.getTotalVehicleLength()>p.run.splitA) p.platformCleared=true;
        boolean waitForFront = plan(p.run.home.area).reverseAfterSplit();
        if ((waitForFront && !p.platformCleared) || !closed(v) || !openAhead(v,index,positions)) return true;
        if (blockedDistance(v,index,positions,0,true)>=0) return true;
        v.startUp(v.getDepartureIndex(),(long)get(v,"sidingDepartureTime")+p.heldMillis);
        if (speed(v)>0) {
            p.departed = true;
            if (p.run.joinA>0 && front!=null && part(front)!=null) {
                long difference = p.run.offset+p.heldMillis;
                part(front).adjustment = Math.max(0,difference);
                p.adjustment = Math.max(0,-difference);
            }
            // The rear is still within the platform. Do not make it call at the same stop again.
            double actual = progress(v);
            set(v,"railProgress",p.run.splitB+0.000004);
            call(v,"setNextStoppingIndex");
            set(v,"railProgress",actual);
        }
        return true;
    }
    private void combine(Vehicle front) {
        if (speed(front)>0 || !closed(front)) return;
        for (Vehicle rear : vehicles(home)) {
            Part other = part(rear);
            if (other == null || !other.rear || other.pair != part(front).pair || speed(rear)>0 || !closed(rear)) continue;
            if (front.getReversed()!=rear.getReversed()) continue;
            double a = joinA-progress(front), b = joinB-progress(rear);
            double length = a < b ? front.vehicleExtraData.getTotalVehicleLength() : rear.vehicleExtraData.getTotalVehicleLength();
            boolean aligned = Math.abs(a) <= home.getTransportMode().stoppingSpace + 1
                    && Math.abs(b) <= home.getTransportMode().stoppingSpace + 1;
            if (!aligned) continue;
            VehicleExtraData first = front.vehicleExtraData;
            set(front,"vehicleExtraData",extra(home,home.getVehicleCars()));
            set(front.vehicleExtraData,"hasRidingEntityUpdate",true);
            first.iterateRidingEntities(r -> transfer(r,front,0));
            rear.vehicleExtraData.iterateRidingEntities(r -> transfer(r,front,cut));
            set(front,"railProgress",joinA);
            set(front,"elapsedDwellTime",Math.max((long)get(front,"elapsedDwellTime"),(long)get(rear,"elapsedDwellTime")));
            set(front,"sidingDepartureTime",sim.getCurrentMillis()-(long)home.getTimeAlongRoute(joinA));
            call(front,"setNextStoppingIndex");
            part(front).joined = true;
            vehicles(home).remove(rear);
            return;
        }
    }
}
