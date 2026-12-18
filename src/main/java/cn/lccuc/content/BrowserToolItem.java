package cn.lccuc.content;

import cn.lccuc.browser.BrowserRuntime;
import cn.lccuc.network.BrowserNetworking;
import com.google.gson.JsonObject;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemUsageContext;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import net.minecraft.util.Hand;
import net.minecraft.util.TypedActionResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;
import net.minecraft.entity.player.PlayerEntity;

public final class BrowserToolItem extends Item {
    public enum Kind { MOUSE, PAGE_PEN, SETTINGS, CONNECTION }
    private final Kind kind;

    public BrowserToolItem(Kind kind) {
        super(new Settings().maxCount(1));
        this.kind = kind;
    }

    @Override
    public ActionResult useOnBlock(ItemUsageContext context) {
        if (!(context.getPlayer() instanceof ServerPlayerEntity player)) return ActionResult.SUCCESS;
        BlockEntity entity = CityModCompat.toolTarget(context.getWorld(), context.getBlockPos());
        ProcessorBlockEntity processorTarget = CityModCompat.processor(entity);
        ItemStack stack = context.getStack();
        if (kind == Kind.CONNECTION) {
            if (processorTarget != null && player.isSneaking()) {
                var processor = processorTarget;
                if (mayEdit(player, processor.owner())) {
                    bind(stack, processor);
                    player.sendMessage(Text.literal("已绑定处理器，可右键连接屏幕/音响，左键移除连接"), true);
                }
            } else if (entity instanceof ScreenBlockEntity screen) {
                ProcessorBlockEntity processor = bound(player, stack);
                if (processor != null && mayEdit(player, processor.owner()) && mayEdit(player, screen.owner())) {
                    if (processor.getPos().getSquaredDistance(screen.getPos()) > 128 * 128) {
                        player.sendMessage(Text.literal("屏幕/音响与处理器距离不能超过 128 格"), true);
                    } else if (processor.screens().size() >= 64 && !processor.screens().contains(screen.getPos())) {
                        player.sendMessage(Text.literal("每个处理器最多连接 64 块屏幕/音响"), true);
                    } else {
                        unlink(screen);
                        screen.connect(processor);
                        processor.addScreen(screen.getPos());
                        player.sendMessage(Text.literal("屏幕/音响已连接，共 " + processor.screens().size() + " 块"), true);
                    }
                }
            } else player.sendMessage(Text.literal("先 Shift + 右键处理器，再右键屏幕/音响"), true);
        } else if (kind == Kind.SETTINGS) {
            if (entity instanceof CityScreenBlockEntity city && city.processor() != null) {
                if (player.isSneaking() && mayEdit(player, processorTarget.owner())) BrowserNetworking.openProcessor(player, processorTarget, false);
            } else if (entity instanceof ScreenBlockEntity screen && mayEdit(player, screen.owner())) {
                if (screen instanceof SpeakerBlockEntity) BrowserNetworking.openAudioSettings(player, screen);
                else BrowserNetworking.openScreenSettings(player, screen);
            } else if (processorTarget != null && mayEdit(player, processorTarget.owner())) {
                BrowserNetworking.openProcessor(player, processorTarget, false);
            }
        } else if (kind == Kind.MOUSE && processorTarget != null) {
            if (mayEdit(player, processorTarget.owner())) BrowserNetworking.openProcessor(player, processorTarget, true);
        } else if (kind == Kind.PAGE_PEN) {
            if (processorTarget != null) {
                var processor = processorTarget;
                if (mayEdit(player, processor.owner())) {
                    bind(stack, processor);
                    if (player.isSneaking()) player.sendMessage(Text.literal("翻页笔已绑定处理器，右键下一页，左键上一页"), true);
                    else page(player, stack, context.getBlockPos(), "pageDown");
                }
            } else page(player, stack, context.getBlockPos(), player.isSneaking() ? "pageUp" : "pageDown");
        }
        return ActionResult.SUCCESS;
    }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity player, Hand hand) {
        ItemStack stack = player.getStackInHand(hand);
        if (kind == Kind.PAGE_PEN) {
            if (player instanceof ServerPlayerEntity serverPlayer) {
                page(serverPlayer, stack, null, player.isSneaking() ? "pageUp" : "pageDown");
            }
            return TypedActionResult.success(stack, world.isClient);
        }
        return TypedActionResult.pass(stack);
    }

    public static boolean mayEdit(ServerPlayerEntity player, java.util.UUID owner) {
        if (owner == null || owner.equals(player.getUuid()) || player.hasPermissionLevel(2)) return true;
        player.sendMessage(Text.literal("只有放置者或管理员可以操作此设备"), true);
        return false;
    }

    private static void bind(ItemStack stack, ProcessorBlockEntity processor) {
        NbtCompound nbt = stack.getOrCreateNbt();
        nbt.putLong("Processor", processor.getPos().asLong());
        nbt.putString("Dimension", processor.getWorld().getRegistryKey().getValue().toString());
        nbt.putUuid("SessionId", processor.sessionId());
    }

    private static ProcessorBlockEntity bound(ServerPlayerEntity player, ItemStack stack) {
        NbtCompound nbt = stack.getNbt();
        if (nbt == null || !nbt.contains("Processor") || !nbt.containsUuid("SessionId") ||
                !player.getWorld().getRegistryKey().getValue().toString().equals(nbt.getString("Dimension"))) {
            player.sendMessage(Text.literal("请先 Shift + 右键绑定当前维度的处理器"), true);
            return null;
        }
        BlockPos pos = BlockPos.fromLong(nbt.getLong("Processor"));
        if (player.squaredDistanceTo(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) > 128 * 128 ||
                !player.getWorld().isChunkLoaded(pos)) {
            player.sendMessage(Text.literal("处理器过远或所在区块未加载"), true);
            return null;
        }
        var processor = CityModCompat.processor(player.getWorld().getBlockEntity(pos));
        if (processor != null &&
                processor.sessionId().equals(nbt.getUuid("SessionId"))) return processor;
        player.sendMessage(Text.literal("原处理器已不存在，请重新绑定"), true);
        return null;
    }

    public static void disconnect(ServerPlayerEntity player, ItemStack stack, ScreenBlockEntity screen) {
        ProcessorBlockEntity processor = bound(player, stack);
        if (processor != null && mayEdit(player, processor.owner()) && mayEdit(player, screen.owner())) {
            if (!processor.sessionId().equals(screen.sessionId())) {
                player.sendMessage(Text.literal("这块屏幕/音响未连接到绑定的处理器"), true);
                return;
            }
            unlink(screen);
            player.sendMessage(Text.literal("已移除此屏幕/音响的连接"), true);
        }
    }

    private static void unlink(ScreenBlockEntity screen) {
        BlockPos source = screen.processorPos();
        if (source != null && screen.getWorld().isChunkLoaded(source)) {
            var previous = CityModCompat.processor(screen.getWorld().getBlockEntity(source));
            if (previous != null && previous.sessionId().equals(screen.sessionId())) previous.removeScreen(screen.getPos());
        }
        screen.disconnect();
    }

    public static void page(ServerPlayerEntity player, ItemStack stack, BlockPos target, String type) {
        ProcessorBlockEntity processor = null;
        if (target != null && player.getWorld().getBlockEntity(target) instanceof ScreenBlockEntity screen && screen.processorPos() != null) {
            if (player.getWorld().isChunkLoaded(screen.processorPos())) {
                var source = CityModCompat.processor(player.getWorld().getBlockEntity(screen.processorPos()));
                if (source != null && source.sessionId().equals(screen.sessionId())) processor = source;
            }
        }
        if (processor == null) processor = bound(player, stack);
        if (processor != null && mayEdit(player, processor.owner())) {
            if (player.getItemCooldownManager().isCoolingDown(ModContent.PAGE_PEN)) return;
            player.getItemCooldownManager().set(ModContent.PAGE_PEN, 4);
            JsonObject action = new JsonObject(); action.addProperty("type", type);
            BrowserRuntime.action(processor, action, player);
        }
    }
}
