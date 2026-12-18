package cn.lccuc.builder;

import com.sun.net.httpserver.HttpServer;
import net.fabricmc.fabric.api.gametest.v1.FabricGameTest;
import net.minecraft.block.Blocks;
import net.minecraft.registry.Registries;
import net.minecraft.test.GameTest;
import net.minecraft.test.TestContext;
import net.minecraft.util.math.BlockPos;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class BuildTests implements FabricGameTest {
    private static final Studio LOCAL=new Studio(null,null,null,90);
    private static Studio.Request request(int[] a,int[] b,String type,String prompt,String rev) {
        return new Studio.Request("preview",rev,type,Studio.LOCAL,a,b,prompt);
    }
    private static void reject(TestContext c,Runnable fn) {
        try { fn.run(); } catch(IllegalArgumentException ok) {return;}
        c.assertTrue(false,"expected rejection");
    }
    @GameTest(templateName=EMPTY_STRUCTURE)
    public void studioDesigns(TestContext c) {
        int[] a={-9,64,70}, b={10,85,90};
        for (String type:Blueprint.TYPES) {
            var first=LOCAL.generate(request(b,a,type,"两层 蓝色",null),null);
            var second=LOCAL.generate(request(a,b,type,"加一层，去掉绿化",first.id().toString()),first);
            var p=second.plan();
            c.assertTrue(p.site.x()==-9 && p.site.w()==20 && p.site.h()==22 && p.site.d()==21 && p.height<=22,"inclusive bounds");
            c.assertTrue(p.design.floors()==3 && p.design.accent().equals("blue_concrete") && !p.design.trees(),"revision preserves design");
            c.assertTrue(second.history().size()==2 && !Arrays.equals(p.cells,first.plan().cells),"revised geometry");
            c.assertTrue(Arrays.equals(p.cells,Base64.getDecoder().decode(p.encoded())),"lossless transport");
            var small=LOCAL.generate(request(new int[3],new int[]{14,7,14},type,"20层，缩窄",null),null);
            c.assertTrue(small.plan().height<=8 && small.plan().design.floors()==1,"minimum site");
            reject(c,()-> LOCAL.generate(request(a,b,type,"",first.id().toString()),second));
        }
        var tiny=LOCAL.generate(request(a,a,"商场","",null),null);
        c.assertTrue(tiny.plan().count==1,"one block site");
        reject(c,()->Blueprint.Site.between(a,new int[]{Integer.MAX_VALUE,85,90}));
        var big=LOCAL.generate(request(new int[3],new int[]{159,70,99},"办公楼","十层",null),null);
        var preview=Studio.JSON.fromJson(big.packet(),Studio.Preview.class);
        c.assertTrue(big.plan().count>32000 && big.packet().length()<4096 && Arrays.equals(preview.rebuild().cells,big.plan().cells),"large deterministic preview");
        reject(c,()->Blueprint.Site.between(new int[3],new int[]{29000000,128,29000000}));
        c.complete();
    }
    @GameTest(templateName=EMPTY_STRUCTURE)
    public void studioConstruction(TestContext c) {
        var world=c.getWorld();
        var start=c.getAbsolutePos(new BlockPos(0,40,0));
        int[] a={start.getX(),start.getY(),start.getZ()}, b={a[0]+14,a[1]+12,a[2]+14};
        var plan=LOCAL.generate(request(a,b,"办公楼","两层",null),null).plan();
        var obstacle=start.add(7,0,7);
        world.setBlockState(obstacle, Blocks.DIAMOND_BLOCK.getDefaultState());
        reject(c,()->new Construction(world,plan));
        c.assertTrue(world.isAir(start),"no writes on failed preflight");
        world.removeBlock(obstacle,false);
        var interrupted=new Construction(world,plan);
        c.assertTrue(!interrupted.advance(32),"job is sliced");
        world.setBlockState(obstacle,Blocks.DIAMOND_BLOCK.getDefaultState());
        reject(c,()->interrupted.advance(512));
        interrupted.rollback();
        c.assertTrue(world.isAir(start) && world.getBlockState(obstacle).isOf(Blocks.DIAMOND_BLOCK),"rollback preserves conflicts");
        world.removeBlock(obstacle,false);
        var job=new Construction(world,plan);
        while(!job.advance(128)) { }
        for (int i=0;i<plan.cells.length;i++) {
            var state=world.getBlockState(start.add(i%15,i/225,i/15%15));
            c.assertTrue(Registries.BLOCK.getId(state.getBlock()).getPath().equals(Blueprint.MATERIALS.get(plan.cells[i])),"preview mismatch "+i);
        }
        job.rollback();
        c.complete();
    }

    @GameTest(templateName=EMPTY_STRUCTURE)
    public void studioModelTransport(TestContext c) throws Exception {
        var mock=HttpServer.create(new InetSocketAddress("127.0.0.1",0),1);
        mock.createContext("/v1/chat/completions",e->{
            try(e) {
                String request=new String(e.getRequestBody().readAllBytes(),StandardCharsets.UTF_8);
                var detail=new Blueprint.Detail(0,1,0,0,request.contains("越界")?16:3,0,"sea_lantern");
                var design=new Blueprint.Design(2,"bricks",request.contains("无效材质")?"tnt":"red_concrete",false,true,true,true,false,1,List.of(detail));
                byte[] json=Studio.JSON.toJson(Map.of("choices",List.of(Map.of("message",Map.of("content",Studio.JSON.toJson(design)))))).getBytes(StandardCharsets.UTF_8);
                e.sendResponseHeaders(200,json.length);e.getResponseBody().write(json);
            }
        });
        mock.start();
        try {
            var cfg=new StudioConfig();
            cfg.baseUrl="http://127.0.0.1:"+mock.getAddress().getPort()+"/v1/";
            cfg.models=List.of("test");
            var studio=cfg.planner();
            int[] a=new int[3], b=new int[]{16,15,18};
            var draft=studio.generate(new Studio.Request("preview",null,"商场","test",a,b,"红色"),null);
            c.assertTrue(draft.plan().design.accent().equals("red_concrete"),"model result applied");
            c.assertTrue(draft.plan().cells[17*19*3]==Blueprint.MATERIALS.indexOf("sea_lantern"),"custom column added");
            reject(c,()->studio.generate(new Studio.Request("preview",null,"商场","test",a,b,"越界"),null));
            reject(c,()->studio.generate(new Studio.Request("preview",null,"商场","test",a,b,"无效材质"),null));
        } finally {mock.stop(0);}
        c.complete();
    }
}
