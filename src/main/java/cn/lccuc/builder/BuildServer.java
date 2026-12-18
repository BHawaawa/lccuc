package cn.lccuc.builder;

import cn.lccuc.Lccuc;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.BlockPos;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import static net.minecraft.server.command.CommandManager.literal;

public final class BuildServer {
    public static final Identifier OPEN=Lccuc.id("build_open"), REQUEST=Lccuc.id("build_request"), RESULT=Lccuc.id("build_result");
    private static Studio studio;
    private static StudioWeb web;
    private static int blocksPerTick;
    private static final Map<UUID,BuildServer> sessions=new HashMap<>();
    private static final ExecutorService workers=Executors.newFixedThreadPool(3,r -> {
        Thread t=new Thread(r,"lccuc-planner"); t.setDaemon(true); return t;
    });
    private static BuildServer active;
    private final ServerPlayerEntity player;
    private final ServerWorld world;
    private final UUID session=UUID.randomUUID();
    private Studio.Draft draft;
    private UUID pending;
    private Construction job;
    private long lastRequest;

    private BuildServer(ServerPlayerEntity player) { this.player=player; world=player.getServerWorld(); }

    public static void register() {
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            var config=StudioConfig.load();
            studio=config.planner(); blocksPerTick=config.blocksPerTick;
            if (server.isDedicated()) web=config.startWeb(studio);
        });
        CommandRegistrationCallback.EVENT.register((dispatcher,registries,environment) -> dispatcher.register(literal("lccuc_build")
                .requires(source -> source.hasPermissionLevel(2)).executes(ctx -> {
                    var player=ctx.getSource().getPlayerOrThrow();
                    if (!ServerPlayNetworking.canSend(player,OPEN)) {
                        ctx.getSource().sendError(Text.literal("请安装同版本灵创工艺客户端")); return 0;
                    }
                    var old=sessions.get(player.getUuid());
                    if (old!=null && old.pending!=null) { ctx.getSource().sendError(Text.literal("请等待本轮操作完成")); return 0; }
                    var s=new BuildServer(player);
                    sessions.put(player.getUuid(),s);
                    var packet=PacketByteBufs.create();
                    packet.writeUuid(s.session).writeString(Studio.JSON.toJson(studio.models)).writeString(Studio.JSON.toJson(WorldEditSelection.read(player)));
                    ServerPlayNetworking.send(player,OPEN,packet);
                    return 1;
                })));
        ServerPlayNetworking.registerGlobalReceiver(REQUEST,(server,player,handler,buf,sender) -> {
            UUID session=buf.readUuid(), request=buf.readUuid();
            String body=buf.readString(6000);
            server.execute(() -> {
                var s=sessions.get(player.getUuid());
                if (s!=null && s.player==player && s.session.equals(session) && s.pending==null) s.submit(server,request,body);
            });
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> { if (active!=null) active.tick(); });
        ServerPlayConnectionEvents.DISCONNECT.register((handler,server) -> sessions.remove(handler.player.getUuid()));
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            if (active!=null) active.job.rollback();
            active=null; sessions.clear();
            if(web!=null) { web.close(); web=null; }
            studio=null;
        });
    }

    private void check() {
        if (sessions.get(player.getUuid())!=this || !player.hasPermissionLevel(2) || player.isSpectator() || player.getServerWorld()!=world
                || !player.isAlive()) throw new IllegalArgumentException("玩家或维度已变化，请重新打开工坊");
    }
    private void validate(Blueprint.Site s) {
        for (var pos:List.of(new BlockPos(s.x(),s.y(),s.z()),new BlockPos(s.x()+s.w()-1,s.y()+s.h()-1,s.z()+s.d()-1))) {
            if (world.isOutOfHeightLimit(pos) || !world.getWorldBorder().contains(pos))
                throw new IllegalArgumentException("选区超出世界边界或高度");
        }
    }
    private void submit(MinecraftServer server, UUID request, String body) {
        pending=request;
        try {
            check();
            var r=Studio.JSON.fromJson(body,Studio.Request.class);
            if ("commit".equals(r.action())) {
                if (active!=null) throw new IllegalArgumentException("服务器正在施工，请稍后重试");
                if (draft==null || !draft.id().toString().equals(r.revision())) throw new IllegalArgumentException("方案已过期，请重新预览");
                validate(draft.plan().site);
                job=new Construction(world,draft.plan());
                active=this;
                return;
            }
            if (!"preview".equals(r.action())) throw new IllegalArgumentException("未知操作");
            if (System.nanoTime()-lastRequest<300_000_000L && lastRequest!=0) throw new IllegalArgumentException("操作过快，请稍后重试");
            lastRequest=System.nanoTime();
            validate(Blueprint.Site.between(r.a(),r.b()));
            var previous=draft;
            Studio planner=studio;
            CompletableFuture.supplyAsync(() -> {
                var generated=planner.generate(r,previous);
                return Map.entry(generated,generated.packet());
            },workers).whenComplete((next,error) -> server.execute(() -> {
                if (sessions.get(player.getUuid())!=this) return;
                if (error!=null) fail(error.getCause());
                else { draft=next.getKey(); reply(next.getValue()); }
            }));
        } catch(RuntimeException e) { fail(e); }
    }
    private void tick() {
        try {
            check();
            if (!job.advance(blocksPerTick)) return;
        } catch(RuntimeException e) {
            active=null; job.rollback(); job=null; fail(e); return;
        }
        active=null; job=null;
        String message="已生成"+draft.type()+"，共 "+draft.plan().count+" 个方块";
        Lccuc.LOGGER.info("{} {} {} {}",player.getGameProfile().getName(),message,world.getRegistryKey().getValue(),draft.plan().site);
        draft=null;
        player.sendMessage(Text.literal(message));
        reply(Studio.JSON.toJson(Map.of("done",message)));
    }
    private void fail(Throwable error) {
        reply(Studio.JSON.toJson(Map.of("error",error instanceof IllegalArgumentException && error.getMessage()!=null?error.getMessage():"请求无效，请检查参数")));
    }
    private void reply(String json) {
        if (sessions.get(player.getUuid())==this) {
            var buf=PacketByteBufs.create();
            buf.writeUuid(pending).writeByteArray(json.getBytes(StandardCharsets.UTF_8));
            ServerPlayNetworking.send(player,RESULT,buf);
        }
        pending=null;
    }
}
