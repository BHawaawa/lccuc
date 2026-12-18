package cn.lccuc.builder;

import cn.lccuc.Lccuc;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.world.World;
import java.lang.reflect.InvocationTargetException;

/** Optional WorldEdit 7 Fabric bridge. Resolve mapped Minecraft parameter types via class literals. */
final class WorldEditSelection {
    static int[][] read(ServerPlayerEntity player) {
        if (!FabricLoader.getInstance().isModLoaded("worldedit")) return null;
        try {
            Class<?> we=Class.forName("com.sk89q.worldedit.fabric.FabricWorldEdit");
            Object mod=we.getField("inst").get(null);
            Object session=we.getMethod("getSession",ServerPlayerEntity.class).invoke(mod,player);
            Object world=we.getMethod("getWorld",World.class).invoke(mod,player.getServerWorld());
            Object region=session.getClass().getMethod("getSelection",Class.forName("com.sk89q.worldedit.world.World")).invoke(session,world);
            if (!Class.forName("com.sk89q.worldedit.regions.CuboidRegion").isInstance(region)) return null;
            return new int[][]{corner(region,"getMinimumPoint"),corner(region,"getMaximumPoint")};
        } catch (InvocationTargetException incomplete) {
            return null;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            Lccuc.LOGGER.warn("无法读取 WorldEdit 选区",e); return null;
        }
    }
    private static int[] corner(Object region,String method) throws ReflectiveOperationException {
        Object v=region.getClass().getMethod(method).invoke(region);
        int[] xyz=new int[3];
        for(int i=0;i<3;i++) xyz[i]=(int)v.getClass().getMethod("getBlock"+"XYZ".charAt(i)).invoke(v);
        return xyz;
    }
}
