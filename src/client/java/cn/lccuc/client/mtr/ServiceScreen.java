package cn.lccuc.client.mtr;

import cn.lccuc.Lccuc;
import cn.lccuc.mtr.MtrCommands;
import cn.lccuc.mtr.SplitPlan;
import com.google.gson.Gson;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.text.Text;

final class ServiceScreen extends Screen {
    private static final String[] LABELS = {"去程（上行）前车", "去程（上行）后车", "回程（下行）前车", "回程（下行）后车"};
    private final Screen parent;
    private final long id;
    private final boolean siding;
    private final long[] selected = new long[4];
    private boolean multi, join, reverseAfterSplit;
    private SplitPlan.View view;
    private String status = "读取中…", front = "", rear = "";
    private int top;

    private ServiceScreen(Screen parent,long id,boolean siding) {
        super(Text.literal(siding ? "车辆分离位置" : "运行模式"));
        this.parent = parent;
        this.id = id;
        this.siding = siding;
    }
    private static Object field(Object screen,String name) throws ReflectiveOperationException {
        for (Class<?> c = screen.getClass(); c!=null; c=c.getSuperclass()) {
            try {
                var f = c.getDeclaredField(name);
                f.setAccessible(true);
                return f.get(screen);
            } catch (NoSuchFieldException ignored) { }
        }
        throw new NoSuchFieldException(name);
    }
    static void register() {
        ScreenEvents.AFTER_INIT.register((client,screen,width,height) -> {
            boolean siding = screen.getClass().getName().equals("org.mtr.mod.screen.SidingScreen");
            if (!siding && !screen.getClass().getName().equals("org.mtr.mod.screen.EditDepotScreen")) return;
            if (!ClientPlayNetworking.canSend(MtrCommands.SERVICE) || client.player==null || !client.player.hasPermissionLevel(2)) return;
            try {
                Object data = field(screen,siding ? "savedRailBase" : "data");
                long id = (long)data.getClass().getMethod("getId").invoke(data);
                int left = siding ? 45 : (int)field(screen,"rightPanelsX");
                int w = siding ? Math.min(300,width-90) : Math.min(140,(width-left)/2);
                int y = siding ? Math.min(238,height-47) : 104;
                int x = siding ? (width-w)/2 : left;
                var button = ButtonWidget.builder(Text.literal(siding ? "车辆分离位置" : "运行模式"),b -> {
                    var editor = new ServiceScreen(screen,id,siding);
                    client.setScreen(editor);
                    editor.send(false);
                }).dimensions(x,y,w,20).build();
                Screens.getButtons(screen).add(button);
                if (!siding) {
                    var repeat = (net.minecraft.client.gui.widget.ClickableWidget)field(screen,"checkboxRepeatIndefinitely");
                    ScreenEvents.beforeRender(screen).register((sc,ctx,mx,my,delta) -> button.setY(repeat.getY()+(repeat.visible ? 20 : 0)));
                }
            } catch (ReflectiveOperationException e) { Lccuc.LOGGER.warn("读取车厂或侧线失败",e); }
        });
        ClientPlayNetworking.registerGlobalReceiver(MtrCommands.SERVICE,(client,handler,buf,sender) -> {
            long id = buf.readLong();
            boolean siding = buf.readBoolean(), save = buf.readBoolean();
            String response = buf.readString(500000);
            client.execute(() -> {
                if (client.getNetworkHandler()!=handler || !(client.currentScreen instanceof ServiceScreen s) || s.id!=id || s.siding!=siding) return;
                if (!response.startsWith("{")) { s.status=response; return; }
                s.view = new Gson().fromJson(response,SplitPlan.View.class);
                var p = s.view.plan();
                s.multi=p.multi(); s.join=p.join(); s.reverseAfterSplit=p.reverseAfterSplit();
                s.selected[0]=p.frontUp(); s.selected[1]=p.rearUp(); s.selected[2]=p.frontDown(); s.selected[3]=p.rearDown();
                int cut = s.view.cut()>0 ? s.view.cut() : s.view.count()/2;
                if (cut>0) { s.front="1-"+cut; s.rear=(cut+1)+"-"+s.view.count(); }
                s.status=(save ? "已保存 · " : "")+s.view.status();
                s.clearAndInit();
            });
        });
    }
    private void send(boolean save) {
        var buf = PacketByteBufs.create();
        buf.writeLong(id).writeBoolean(siding).writeBoolean(save);
        if (save) {
            if (siding) {
                try { SplitPlan.cut(front,rear,view.count()); }
                catch (IllegalArgumentException e) { status=e.getMessage(); return; }
                buf.writeString(front).writeString(rear);
            } else {
                buf.writeBoolean(multi).writeBoolean(join);
                for (long value : selected) buf.writeLong(value);
                buf.writeBoolean(reverseAfterSplit);
            }
            status="保存中…";
        }
        ClientPlayNetworking.send(MtrCommands.SERVICE,buf);
    }
    private void button(int x,int y,int w,String label,Runnable action) {
        addDrawableChild(ButtonWidget.builder(Text.literal(label),b -> action.run()).dimensions(x,y,w,20).build());
    }
    private void cycle(int slot,int delta) {
        var routes = view.routes();
        if (routes.isEmpty()) { status="本车厂没有可用线路"; return; }
        int index = -1;
        for (int i=0;i<routes.size();i++) if (routes.get(i).id()==selected[slot]) index=i;
        selected[slot]=routes.get(Math.floorMod(index<0 && delta<0 ? -1 : index+delta,routes.size())).id();
        status="保存后刷新路径并识别分离站";
        clearAndInit();
    }
    @Override protected void init() {
        top=Math.max(4,(height-242)/2);
        int w=Math.min(360,width-24), x=(width-w)/2;
        button(width/2+2,top+214,100,"返回",this::close);
        if (view==null) return;
        button(width/2-102,top+214,100,"保存",() -> send(true));
        if (siding) {
            for (int i=0;i<2;i++) {
                boolean first=i==0;
                var input = new TextFieldWidget(textRenderer,width/2-10,top+44+i*32,110,20,Text.literal(first ? "前车" : "后车"));
                input.setMaxLength(24);
                input.setText(first ? front : rear);
                input.setChangedListener(value -> { if (first) front=value; else rear=value; });
                addDrawableChild(input);
            }
            return;
        }
        button(x,top+18,w,multi ? "多终点模式" : "普通运行模式",() -> { multi=!multi; status=multi ? "选择前后车的去程与回程线路" : "使用车厂「编辑指令」"; clearAndInit(); });
        if (!multi) return;
        for (int i=0;i<4;i++) {
            int slot=i, y=top+41+i*23;
            String name=view.routes().stream().filter(r -> r.id()==selected[slot]).map(SplitPlan.Choice::name).findFirst().orElse("请选择线路");
            button(x+94,y,20,"‹",() -> cycle(slot,-1));
            button(x+115,y,w-136,name,() -> cycle(slot,1));
            button(x+w-20,y,20,"›",() -> cycle(slot,1));
        }
        button(x,top+134,w,"回程在分离站重联："+(join ? "是" : "否"),() -> { join=!join; clearAndInit(); });
        button(x,top+157,w,"解编后发车："+(reverseAfterSplit ? "等待前车离台" : "直接开出"),() -> { reverseAfterSplit=!reverseAfterSplit; clearAndInit(); });
    }
    @Override public void render(DrawContext ctx,int mx,int my,float delta) {
        renderBackground(ctx);
        ctx.drawCenteredTextWithShadow(textRenderer,title,width/2,top,0xffffff);
        if (siding) {
            ctx.drawTextWithShadow(textRenderer,"前部分车厢范围",width/2-102,top+50,0xffffff);
            ctx.drawTextWithShadow(textRenderer,"后部分车厢范围",width/2-102,top+82,0xffffff);
            ctx.drawCenteredTextWithShadow(textRenderer,"关门后分离，可选择后车直接开出或等待前车离台后开出",width/2,top+118,0xaaaaaa);
        } else if (multi) for (int i=0;i<4;i++) ctx.drawTextWithShadow(textRenderer,LABELS[i],Math.max(12,width/2-180),top+47+i*23,0xffffff);
        ctx.drawTextWrapped(textRenderer,Text.literal(status),Math.max(12,width/2-180),top+187,Math.min(360,width-24),0xffdd88);
        super.render(ctx,mx,my,delta);
    }
    @Override public void close() { client.setScreen(parent); }
}
