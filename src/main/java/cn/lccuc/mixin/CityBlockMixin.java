package cn.lccuc.mixin;

import cn.lccuc.content.CityModCompat;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;

@Pseudo
@Mixin(targets = {
        "com.xbzstudio.citymod.block.genericblocks.Power",
        "com.xbzstudio.citymod.block.genericblocks.GenericLightBlock",
        "com.xbzstudio.citymod.block.genericblocks.GenericMetalBlock",
        "com.xbzstudio.citymod.block.genericblocks.GenericGlassBlock",
        "com.xbzstudio.citymod.block.genericblocks.GenericSignBlock"
}, remap = false)
abstract class CityBlockMixin implements CityModCompat.Provider { }
