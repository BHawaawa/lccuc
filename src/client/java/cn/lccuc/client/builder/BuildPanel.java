package cn.lccuc.client.builder;

import cn.lccuc.builder.*;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.*;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderEvents;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.*;
import net.minecraft.client.render.*;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import net.minecraft.util.hit.*;
import net.minecraft.util.math.*;
import org.lwjgl.glfw.GLFW;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CompletableFuture;

public final class BuildPanel extends Screen {
    public record View(Vec3d position,float yaw,float pitch) {}
    private static BuildPanel current;
    private final String dimension;
    private final UUID session;
    private final List<String> models;
    private final int[][] selection;
    private final String[] values=new String[2];
    private final TextFieldWidget[] coords=new TextFieldWidget[2];
    private TextFieldWidget prompt;
    private ButtonWidget generate,commit,typeButton,modelButton;
    private String input="",status="输入需求后生成预览",source="手动范围";
    private int picking=-1,type,model,side,scroll;
    private boolean held,confirm,hidden,drag;
    private UUID pending;
    private Studio.Preview draft;
    private Blueprint plan;
    private GhostMesh mesh;
    private Vec3d target;
    private float yaw=148,pitch=27;
    private double distance;
    private final List<ClickableWidget> editor=new ArrayList<>();
    private List<net.minecraft.text.OrderedText> messages=List.of();

    private BuildPanel(MinecraftClient mc,UUID session,List<String> models,int[][] selection) {
        super(Text.literal("AI 建筑工坊"));
        this.session=session; this.models=models; this.selection=selection;
        dimension=mc.world.getRegistryKey().getValue().toString();
        BlockPos start=mc.player.getBlockPos().add(-20,0,-33);
        values[0]=start.toShortString(); values[1]=start.add(40,19,28).toShortString();
        if(selection!=null) importSelection();
        fit();
    }
    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(BuildServer.OPEN,(mc,handler,buf,sender) -> {
            UUID id=buf.readUuid();
            var models=List.of(Studio.JSON.fromJson(buf.readString(8192),String[].class));
            int[][] selection=Studio.JSON.fromJson(buf.readString(256),int[][].class);
            mc.execute(() -> {
                if(mc.world==null || mc.player==null) return;
                stop(); current=new BuildPanel(mc,id,models,selection); mc.setScreen(current);
            });
        });
        ClientPlayNetworking.registerGlobalReceiver(BuildServer.RESULT,(mc,handler,buf,sender) -> {
            UUID id=buf.readUuid();
            String json=new String(buf.readByteArray(300000),StandardCharsets.UTF_8);
            mc.execute(() -> { if(current!=null && id.equals(current.pending)) current.receive(json); });
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler,mc) -> stop());
        ClientTickEvents.END_CLIENT_TICK.register(mc -> {
            if(current==null) return;
            if(mc.world==null || !mc.world.getRegistryKey().getValue().toString().equals(current.dimension)) {
                if(mc.currentScreen==current) mc.setScreen(null);
                stop(); return;
            }
            if(current.picking>=0 && mc.player!=null) current.pick(mc);
        });
        WorldRenderEvents.AFTER_ENTITIES.register(ctx -> {
            if(camera()==null || ctx.consumers()==null) return;
            var s=current.site(); if(s==null) return;
            var box=new Box(s.x(),s.y(),s.z(),s.x()+s.w(),s.y()+s.h(),s.z()+s.d());
            WorldRenderer.drawBox(ctx.matrixStack(),ctx.consumers().getBuffer(RenderLayer.getLines()),box.expand(.015).offset(ctx.camera().getPos().negate()),.2f,.9f,1,1);
        });
        WorldRenderEvents.LAST.register(ctx -> {
            if(camera()!=null && current.mesh!=null && !current.hidden && current.matches()) current.mesh.draw(ctx);
        });
    }
    private static void stop() {
        if(current!=null) current.release();
        current=null;
    }
    private void release() {if(mesh!=null) mesh.close(); mesh=null;}
    @Override public void removed() { if(picking<0 && current==this) stop(); }
    public static View camera() {
        var p=current;
        if(p==null || MinecraftClient.getInstance().currentScreen!=p || p.target==null) return null;
        return new View(p.target.subtract(Vec3d.fromPolar(p.pitch,p.yaw).multiply(p.distance)),p.yaw,p.pitch);
    }
    private void fit() {
        var s=site(); if(s==null) return;
        double h=plan!=null && matches()?plan.height:s.h();
        target=new Vec3d(s.x()+s.w()*.5,s.y()+h*.46,s.z()+s.d()*.5);
        distance=Math.max(4,Math.sqrt((double)s.w()*s.w()+h*h+(double)s.d()*s.d())*1.17);
        yaw=148; pitch=27;
    }
    private void pick(MinecraftClient mc) {
        if(mc.currentScreen!=null) { picking=-1; mc.setScreen(this); return; }
        boolean pressed=InputUtil.isKeyPressed(mc.getWindow().getHandle(),GLFW.GLFW_KEY_G);
        mc.player.sendMessage(Text.literal("瞄准地面按 G 选择"+(picking==0?"起点 A":"终点 B")+"  ·  Esc 取消"),true);
        if(pressed && !held && mc.crosshairTarget instanceof BlockHitResult hit && hit.getType()==HitResult.Type.BLOCK) {
            BlockPos p=hit.getBlockPos().up();
            if(picking==1 && parse(values[0])[1]==p.getY()) p=p.up(19);
            values[picking++]=p.toShortString();
            if(picking==2) {picking=-1; source="游戏选点"; fit(); mc.setScreen(this);}
        }
        held=pressed;
    }
    private static int[] parse(String value) {
        String[] parts=value.strip().split("[,，\\s]+");
        if(parts.length!=3) throw new NumberFormatException();
        return new int[]{Integer.parseInt(parts[0]),Integer.parseInt(parts[1]),Integer.parseInt(parts[2])};
    }
    private Blueprint.Site site() {
        try {return Blueprint.Site.between(parse(values[0]),parse(values[1]));}
        catch(IllegalArgumentException e) {return null;}
    }
    private boolean matches() {return draft!=null && draft.site().equals(site()) && draft.type().equals(Blueprint.TYPES.get(type)) && draft.model().equals(models.get(model));}
    private void points(int[] a,int[] b) {
        int i=0;
        for(int[] v:List.of(a,b)) {
            values[i]=v[0]+", "+v[1]+", "+v[2];
            if(coords[i]!=null) coords[i].setText(values[i]); i++;
        }
        confirm=false; fit();
    }
    private void importSelection() {points(selection[0],selection[1]);source="WorldEdit 木斧";}
    private void adjust(boolean up) {
        if(site()==null) return;
        var a=parse(values[0]); var b=parse(values[1]);
        if(up) {a[1]++;b[1]++;} else b[1]=a[1]+19;
        points(a,b);
    }
    private ButtonWidget button(int x,int y,int w,String label,Runnable fn) {
        return addDrawableChild(ButtonWidget.builder(Text.literal(label),b -> fn.run()).dimensions(x,y,w,18).build());
    }
    private ButtonWidget edit(int x,int y,int w,String label,Runnable fn) {
        var b=button(x,y,w,label,()->{confirm=false;fn.run();}); editor.add(b);return b;
    }
    @Override protected void init() {
        editor.clear(); side=Math.min(160,Math.max(98,width/4)); int right=width-side+5,w=side-10;
        for(int i=0;i<2;i++) {
            int n=i;
            var field=new TextFieldWidget(textRenderer,17,43+i*22,side-23,16,Text.literal("X Y Z"));
            field.setMaxLength(50);field.setText(values[i]);field.setChangedListener(v->{values[n]=v;confirm=false;source="手动范围";});
            coords[i]=addDrawableChild(field);editor.add(field);
        }
        edit(5,87,w,"游戏选点  G",()->{picking=0;held=false;client.setScreen(null);});
        if(selection!=null) edit(5,108,w,"恢复木斧选区",this::importSelection);
        edit(5,129,w/2-1,"上移 1",()->adjust(true)); edit(6+w/2,129,w/2-1,"高 20",()->adjust(false));
        button(5,165,w,"重置视角",this::fit);
        button(5,186,w/2-1,"俯视",()->pitch=89.9f); button(6+w/2,186,w/2-1,"正视",()->{pitch=0;yaw=180;});
        button(5,207,w,"显示 / 隐藏",()->hidden=!hidden);
        typeButton=edit(right,41,w,"",()->type=(type+1)%Blueprint.TYPES.size());
        modelButton=edit(right,62,w,"",()->model=(model+1)%models.size());
        prompt=new TextFieldWidget(textRenderer,right+1,height-66,w-2,16,Text.literal("建筑需求"));
        prompt.setMaxLength(600);prompt.setText(input);prompt.setPlaceholder(Text.literal("输入需求或修改…"));
        prompt.setChangedListener(v->{input=v;confirm=false;}); editor.add(addDrawableChild(prompt));
        generate=button(right,height-46,w,"生成预览",()->send(false));
        commit=button(right,height-24,w,"确认生成",()->{if(confirm) send(true);else confirm=true;});
        button(width-46,3,41,"退出",this::close);
        history();sync();
    }
    private void history() {
        var lines=new ArrayList<net.minecraft.text.OrderedText>();
        if(draft!=null) for(var turn:draft.history()) {
            lines.addAll(textRenderer.wrapLines(Text.literal("你  "+turn.prompt()).formatted(net.minecraft.util.Formatting.AQUA),side-12));
            lines.addAll(textRenderer.wrapLines(Text.literal(turn.reply()),side-12));
        }
        messages=lines; scroll=0;
    }
    private void send(boolean place) {
        if(pending!=null || (place && !commit.active)) return;
        try {
            var a=parse(values[0]);var b=parse(values[1]);
            Blueprint.Site.between(a,b);
            var name=Blueprint.TYPES.get(type);
            String revision=draft!=null && draft.type().equals(name)?draft.revision().toString():null;
            var data=new Studio.Request(place?"commit":"preview",revision,name,models.get(model),a,b,input.strip());
            var packet=PacketByteBufs.create(); UUID id=UUID.randomUUID();
            packet.writeUuid(session).writeUuid(id).writeString(Studio.JSON.toJson(data),6000);
            ClientPlayNetworking.send(BuildServer.REQUEST,packet);
            confirm=false;pending=id; status=place?"正在分批施工…":"正在生成方案…"; sync();
        } catch(NumberFormatException e) {status="每行请输入 X Y Z 三个整数";}
        catch(IllegalArgumentException e) {status=e.getMessage();}
    }
    private void receive(String body) {
        var obj=JsonParser.parseString(body).getAsJsonObject();
        if(obj.has("error")) {status=obj.get("error").getAsString();pending=null;return;}
        if(obj.has("done")) {status=obj.get("done").getAsString();release();plan=null;draft=null;pending=null;history();return;}
        var next=Studio.JSON.fromJson(obj,Studio.Preview.class);
        CompletableFuture.supplyAsync(next::rebuild).whenComplete((built,error)->client.execute(()->{
            if(current!=this) return;
            pending=null;
            if(error!=null) {status="无法重建预览，请检查版本和内存";return;}
            boolean reset=draft==null || !next.site().equals(draft.site());
            release();plan=built;draft=next;mesh=new GhostMesh(plan);hidden=false;
            prompt.setText("");history();if(reset) fit();status=plan.count+" 个方块 · 仅自己可见";
        }));
    }
    private void sync() {
        for(var widget:editor) widget.active=pending==null;
        typeButton.setMessage(Text.literal(Blueprint.TYPES.get(type)+"  ›"));
        modelButton.setMessage(Text.literal(textRenderer.trimToWidth(models.get(model),side-30)+"  ›"));
        generate.active=pending==null;
        generate.setMessage(Text.literal(draft==null?"生成预览":"更新预览"));
        commit.active=pending==null && matches() && mesh!=null && mesh.ready() && !hidden && input.isBlank();
        commit.setMessage(Text.literal(confirm?"再次确认施工":"确认生成"));
    }
    private boolean center(double x,double y) {return x>=side && x<width-side && y>23 && y<height-18;}
    @Override public boolean mouseClicked(double x,double y,int b) {
        drag=center(x,y); if(drag){setFocused(null);return true;}
        return super.mouseClicked(x,y,b);
    }
    @Override public boolean mouseDragged(double x,double y,int b,double dx,double dy) {
        if(!drag) return super.mouseDragged(x,y,b,dx,dy);
        if(b==0) {yaw+=(float)dx*.6f;pitch=MathHelper.clamp(pitch+(float)dy*.6f,-89,89.9f);}
        else {
            double scale=distance/height*1.35;
            target=target.add(Vec3d.fromPolar(0,yaw+90).multiply(-dx*scale)).add(Vec3d.fromPolar(pitch-90,yaw).multiply(dy*scale));
        }
        return true;
    }
    @Override public boolean mouseScrolled(double x,double y,double amount) {
        if(center(x,y)) distance=MathHelper.clamp(distance*Math.pow(.87,amount),.5,60000000);
        else if(x>width-side) scroll=MathHelper.clamp(scroll+(int)Math.signum(amount)*3,0,Math.max(0,messages.size()-rows()));
        return true;
    }
    @Override public boolean keyPressed(int key,int scan,int mods) {
        if(key==GLFW.GLFW_KEY_ESCAPE && confirm){confirm=false;return true;}
        if(key==GLFW.GLFW_KEY_ENTER && prompt.isFocused()){send(false);return true;}
        return super.keyPressed(key,scan,mods);
    }
    private int rows(){return Math.max(1,(height-172)/11);}
    private void text(DrawContext c,String s,int x,int y,int color) {c.drawTextWithShadow(textRenderer,s,x,y,color);}
    @Override public void render(DrawContext c,int mx,int my,float delta) {
        sync(); int bg=0xee101a28,blue=0xff87daff,r=width-side+5;
        c.fill(0,0,width,24,0xff101a28); c.fill(0,24,side,height,bg); c.fill(width-side,24,width,height,bg);
        c.fill(side,height-18,width-side,height,bg);c.fill(0,23,width,24,0xff398cc7);
        text(c,"AI 建筑工坊",6,8,blue);
        var s=site();String size=s==null?"检查选区":s.w()+" × "+s.h()+" × "+s.d();
        text(c,textRenderer.trimToWidth(size+"   /   "+dimension,width-137),82,8,0xffc5d8eb);
        text(c,source,5,29,blue); text(c,"A",5,47,blue);text(c,"B",5,69,blue);
        text(c,"场景视角",5,152,blue);text(c,"建筑类型 / 模型",r,29,blue);text(c,"设计对话",r,87,blue);
        int end=messages.size()-scroll, start=Math.max(0,end-rows());
        for(int i=start;i<end;i++) c.drawTextWithShadow(textRenderer,messages.get(i),r,99+(i-start)*11,0xffdde7f2);
        String hint=confirm?"将写入当前世界，无法一键撤销。Esc 取消":hidden?"预览已隐藏":mesh!=null && !mesh.ready() && matches()?"正在绘制…":status;
        var lines=textRenderer.wrapLines(Text.literal(hint),width-2*side-10);
        int y=28;for(var line:lines){c.fill(side+3,y-2,side+7+textRenderer.getWidth(line),y+10,0xc0101a28);c.drawTextWithShadow(textRenderer,line,side+5,y,confirm?0xffffb347:0xffeefaff);y+=11;}
        text(c,textRenderer.trimToWidth("左键旋转   右键平移   滚轮缩放",width-side*2-6),side+4,height-13,0xffc3def0);
        super.render(c,mx,my,delta);
        if(modelButton.isHovered()) c.drawTooltip(textRenderer,Text.literal(models.get(model)),mx,my);
    }
    @Override public boolean shouldPause(){return false;}
}
