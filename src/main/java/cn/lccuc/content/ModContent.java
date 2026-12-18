package cn.lccuc.content;

import cn.lccuc.Lccuc;
import cn.lccuc.network.BrowserNetworking;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.minecraft.item.ItemUsageContext;
import net.fabricmc.fabric.api.itemgroup.v1.FabricItemGroup;
import net.fabricmc.fabric.api.object.builder.v1.block.entity.FabricBlockEntityTypeBuilder;
import net.minecraft.block.AbstractBlock;
import net.minecraft.block.Block;
import net.minecraft.block.Blocks;
import net.minecraft.block.entity.BlockEntityType;
import net.minecraft.item.BlockItem;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.ActionResult;
import cn.lccuc.yunbei.LinkWandItem;

public final class ModContent {
    public static final BrowserBlock SCREEN = new BrowserBlock(false,
            AbstractBlock.Settings.copy(Blocks.IRON_BLOCK).strength(2).nonOpaque().noCollision());
    public static final BrowserBlock PROCESSOR = new BrowserBlock(true,
            AbstractBlock.Settings.copy(Blocks.IRON_BLOCK).strength(3));
    public static final BrowserBlock SPEAKER = new BrowserBlock(false, AbstractBlock.Settings.copy(Blocks.NOTE_BLOCK).strength(2));
    public static final Item MOUSE = new BrowserToolItem(BrowserToolItem.Kind.MOUSE);
    public static final Item PAGE_PEN = new BrowserToolItem(BrowserToolItem.Kind.PAGE_PEN);
    public static final Item SETTINGS_WAND = new BrowserToolItem(BrowserToolItem.Kind.SETTINGS);
    public static final Item CONNECTION_TOOL = new BrowserToolItem(BrowserToolItem.Kind.CONNECTION);
    public static final Item YUNBEI_LINK_WAND = new LinkWandItem();
    public static BlockEntityType<SpeakerBlockEntity> SPEAKER_ENTITY;
    public static BlockEntityType<ScreenBlockEntity> SCREEN_ENTITY;
    public static BlockEntityType<CityScreenBlockEntity> CITY_SCREEN_ENTITY;
    public static BlockEntityType<ProcessorBlockEntity> PROCESSOR_ENTITY;

    public static void register() {
        registerBlock("screen", SCREEN);
        registerBlock("speaker", SPEAKER);
        registerBlock("processor", PROCESSOR);
        registerItem("mouse", MOUSE);
        registerItem("page_pen", PAGE_PEN);
        registerItem("settings_wand", SETTINGS_WAND);
        registerItem("connection_tool", CONNECTION_TOOL);
        registerItem("yunbei_link_wand", YUNBEI_LINK_WAND);
        SPEAKER_ENTITY = Registry.register(Registries.BLOCK_ENTITY_TYPE, Lccuc.id("speaker"),
                FabricBlockEntityTypeBuilder.create(SpeakerBlockEntity::new, SPEAKER).build());
        SCREEN_ENTITY = Registry.register(Registries.BLOCK_ENTITY_TYPE, Lccuc.id("screen"),
                FabricBlockEntityTypeBuilder.create(ScreenBlockEntity::new, SCREEN).build());
        PROCESSOR_ENTITY = Registry.register(Registries.BLOCK_ENTITY_TYPE, Lccuc.id("processor"),
                FabricBlockEntityTypeBuilder.create(ProcessorBlockEntity::new, PROCESSOR).build());
        CITY_SCREEN_ENTITY = Registry.register(Registries.BLOCK_ENTITY_TYPE, Lccuc.id("city_screen"),
                FabricBlockEntityTypeBuilder.create(CityScreenBlockEntity::new).build());
        Registry.register(Registries.ITEM_GROUP, Lccuc.id("main"), FabricItemGroup.builder()
                .displayName(Text.translatable("itemGroup.lccuc.main"))
                .icon(() -> new ItemStack(SCREEN))
                .entries((context, entries) -> {
                    entries.add(SCREEN); entries.add(SPEAKER); entries.add(PROCESSOR); entries.add(MOUSE);
                    entries.add(SETTINGS_WAND); entries.add(CONNECTION_TOOL);
                    if (cn.lccuc.yunbei.YunbeiTrafficCompat.loaded()) entries.add(YUNBEI_LINK_WAND);
                }).build());
        UseBlockCallback.EVENT.register((player, world, hand, hit) -> {
            ItemStack stack = player.getStackInHand(hand);
            if (!player.isSpectator() && stack.isOf(YUNBEI_LINK_WAND)) {
                return YUNBEI_LINK_WAND.useOnBlock(new ItemUsageContext(player, hand, hit));
            }
            if (player.isSpectator() || !(stack.getItem() instanceof BrowserToolItem tool)
                    || !CityModCompat.supportsDevice(world.getBlockState(hit.getBlockPos()))) return ActionResult.PASS;
            return tool.useOnBlock(new ItemUsageContext(player, hand, hit));
        });
        AttackBlockCallback.EVENT.register((player, world, hand, pos, direction) -> {
            ItemStack stack = player.getStackInHand(hand);
            if (player.isSpectator()) return ActionResult.PASS;
            var panel = stack.isOf(SETTINGS_WAND) && player.isSneaking()
                    ? CityModCompat.panel(world.getBlockState(pos)) : null;
            if (panel != null && panel.allInOne()) {
                if (!world.isClient && player instanceof ServerPlayerEntity serverPlayer
                        && CityModCompat.toolTarget(world, pos) instanceof CityScreenBlockEntity screen
                        && BrowserToolItem.mayEdit(serverPlayer, screen.owner())) {
                    BrowserNetworking.openScreenSettings(serverPlayer, screen);
                }
                return ActionResult.SUCCESS;
            }
            if (stack.isOf(CONNECTION_TOOL)) {
                if (world.getBlockEntity(pos) instanceof ScreenBlockEntity screen) {
                    if (!world.isClient && player instanceof ServerPlayerEntity serverPlayer) {
                        BrowserToolItem.disconnect(serverPlayer, stack, screen);
                    }
                    return ActionResult.SUCCESS;
                }
                return ActionResult.FAIL;
            }
            if (stack.isOf(PAGE_PEN)) {
                if (!world.isClient && player instanceof ServerPlayerEntity serverPlayer) {
                    BrowserToolItem.page(serverPlayer, stack, pos, "pageUp");
                }
                return ActionResult.SUCCESS;
            }
            return ActionResult.PASS;
        });
    }

    private static void registerBlock(String name, Block block) {
        Registry.register(Registries.BLOCK, Lccuc.id(name), block);
        registerItem(name, new BlockItem(block, new Item.Settings()));
    }

    private static void registerItem(String name, Item item) {
        Registry.register(Registries.ITEM, Lccuc.id(name), item);
    }

    private ModContent() {}
}
