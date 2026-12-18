package cn.lccuc;

import net.fabricmc.api.ModInitializer;
import net.minecraft.util.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import cn.lccuc.content.ModContent;
import cn.lccuc.browser.BrowserRuntime;
import cn.lccuc.network.BrowserNetworking;
import cn.lccuc.mtr.AtpSounds;

/** 灵创工艺的公共入口，用于初始化物品、方块等注册内容。 */
public final class Lccuc implements ModInitializer {
    public static final String MOD_ID = "lccuc";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    public static Identifier id(String path) {
        return new Identifier(MOD_ID, path);
    }

    @Override
    public void onInitialize() {
        ModContent.register();
        AtpSounds.register();
        BrowserNetworking.register();
        BrowserRuntime.register();
        cn.lccuc.builder.BuildServer.register();
        cn.lccuc.mtr.MtrCommands.register();
        cn.lccuc.yunbei.RailSignalService.register();
        LOGGER.info("灵创工艺（{}）初始化完成", MOD_ID);
    }
}
