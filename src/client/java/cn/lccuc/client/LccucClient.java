package cn.lccuc.client;

import net.fabricmc.api.ClientModInitializer;
import cn.lccuc.content.ModContent;
import net.minecraft.client.render.block.entity.BlockEntityRendererFactories;

/** 灵创工艺的客户端入口，用于后续注册渲染、按键和界面。 */
public final class LccucClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        BrowserClient.register();
        cn.lccuc.client.builder.BuildPanel.register();
        cn.lccuc.client.yunbei.YunbeiSignalClient.register();
        cn.lccuc.client.mtr.MtrDriverHud.register();
        cn.lccuc.client.mtr.RailSpeedLimitScreen.register();
        cn.lccuc.client.mtr.RailSuperelevationScreen.register();
        BlockEntityRendererFactories.register(ModContent.SCREEN_ENTITY, ScreenRenderer::new);
        BlockEntityRendererFactories.register(ModContent.CITY_SCREEN_ENTITY, ScreenRenderer::new);
    }
}



