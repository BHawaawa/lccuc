package cn.lccuc.content;

import net.minecraft.block.HorizontalFacingBlock;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/** The same transform drives rendering, picking and server reach validation. */
public final class ScreenGeometry {
    private static Quaternionf cityRotation(ScreenBlockEntity screen) {
        var state = screen.getCachedState();
        var facing = state.contains(net.minecraft.state.property.Properties.FACING)
                ? state.get(net.minecraft.state.property.Properties.FACING) : state.get(HorizontalFacingBlock.FACING);
        return new Quaternionf().rotateY((float)Math.toRadians(-facing.asRotation()));
    }

    public static Quaternionf rotation(ScreenBlockEntity screen) {
        if (screen instanceof CityScreenBlockEntity city && city.panel() != null) return cityRotation(screen);
        float radians = (float)(Math.PI / 180);
        return new Quaternionf()
                .rotateY(-screen.getCachedState().get(HorizontalFacingBlock.FACING).asRotation() * radians)
                .rotateX(screen.rotationX() * radians).rotateY(screen.rotationY() * radians).rotateZ(screen.rotationZ() * radians);
    }

    public static Vec3d center(ScreenBlockEntity screen) {
        return Vec3d.ofCenter(screen.getPos()).add(offset(screen));
    }

    public static Vec3d offset(ScreenBlockEntity screen) {
        if (screen instanceof CityScreenBlockEntity city && city.panel() != null) {
            var panel = city.panel();
            // The default CityMod model faces north; local +X points right as seen by the viewer.
            var delta = cityRotation(screen).transform(new Vector3f(
                    (8 - (panel.left() + panel.right()) / 2) / 16,
                    ((panel.bottom() + panel.top()) / 2 - 8) / 16,
                    (8 - panel.depth()) / 16 + .001f));
            return new Vec3d(delta.x, delta.y, delta.z);
        }
        return new Vec3d(screen.offsetX(), screen.offsetY(), screen.offsetZ());
    }

    private static Vector3f local(ScreenBlockEntity screen, Vec3d vector) {
        return rotation(screen).conjugate().transform(new Vector3f((float)vector.x, (float)vector.y, (float)vector.z));
    }

    public static double distanceSquared(ScreenBlockEntity screen, Vec3d point) {
        Vector3f p = local(screen, point.subtract(center(screen)));
        double dx = Math.max(0, Math.abs(p.x) - screen.width() / 2);
        double dy = Math.max(0, Math.abs(p.y) - screen.height() / 2);
        return dx * dx + dy * dy + p.z * p.z;
    }

    public static Vec3d intersect(ScreenBlockEntity screen, Vec3d origin, Vec3d direction, double reach) {
        Vector3f p = local(screen, origin.subtract(center(screen)));
        Vector3f d = local(screen, direction.normalize());
        if (Math.abs(d.z) < 0.00001 || screen instanceof CityScreenBlockEntity && d.z >= 0) return null;
        double t = -p.z / d.z;
        if (t < 0 || t > reach || Math.abs(p.x + t * d.x) > screen.width() / 2
                || Math.abs(p.y + t * d.y) > screen.height() / 2) return null;
        return origin.add(direction.normalize().multiply(t));
    }

    public static Vec3d target(PlayerEntity player, ScreenBlockEntity screen, double reach) {
        Vec3d eye = player.getEyePos();
        Vec3d point = intersect(screen, eye, player.getRotationVec(1), reach);
        if (point == null) return null;
        var obstacle = player.getWorld().raycast(new RaycastContext(eye, point,
                RaycastContext.ShapeType.COLLIDER, RaycastContext.FluidHandling.NONE, player));
        return obstacle.getType() == HitResult.Type.MISS
                || screen instanceof CityScreenBlockEntity && obstacle.getBlockPos().equals(screen.getPos())
                || eye.squaredDistanceTo(obstacle.getPos()) + 0.0001 >= eye.squaredDistanceTo(point)
                ? point : null;
    }

    private ScreenGeometry() { }
}
