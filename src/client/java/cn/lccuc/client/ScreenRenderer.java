package cn.lccuc.client;

import cn.lccuc.content.ScreenBlockEntity;
import cn.lccuc.content.ScreenGeometry;
import cn.lccuc.Lccuc;
import net.minecraft.client.render.OverlayTexture;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.block.entity.BlockEntityRenderer;
import net.minecraft.client.render.block.entity.BlockEntityRendererFactory;
import net.minecraft.client.util.math.MatrixStack;
import org.joml.Matrix3f;
import org.joml.Matrix4f;

public final class ScreenRenderer<T extends ScreenBlockEntity> implements BlockEntityRenderer<T> {
    public ScreenRenderer(BlockEntityRendererFactory.Context context) {}

    @Override
    public void render(T screen, float tickDelta, MatrixStack matrices, VertexConsumerProvider consumers, int light, int overlay) {
        var state = screen.getCachedState();
        if (net.minecraft.registry.Registries.BLOCK.getId(state.getBlock()).getNamespace().equals("citymod")
                && state.contains(net.minecraft.state.property.Properties.POWERED)
                && !state.get(net.minecraft.state.property.Properties.POWERED)) return;
        BrowserClient.seen(screen);
        BrowserClient.View view = BrowserClient.view(screen.sessionId());
        boolean city = screen instanceof cn.lccuc.content.CityScreenBlockEntity;
        var local = LocalVideoClient.active(screen.sessionId());
        boolean showLocal = local != null && local.visible();
        boolean showBackground = view != null && view.texture != null;
        if (city && !showBackground && !showLocal) return;
        var offset = ScreenGeometry.offset(screen);
        matrices.push();
        matrices.translate(0.5 + offset.x, 0.5 + offset.y, 0.5 + offset.z);
        matrices.multiply(ScreenGeometry.rotation(screen));
        Matrix4f position = matrices.peek().getPositionMatrix();
        Matrix3f normal = matrices.peek().getNormalMatrix();
        float left = -screen.width() / 2, right = screen.width() / 2;
        float bottom = -screen.height() / 2, top = screen.height() / 2;
        if (showBackground || !city) {
            var texture = showBackground ? view.texture : Lccuc.id("textures/block/screen_blank.png");
            var vertex = consumers.getBuffer(city ? RenderLayer.getEntityCutout(texture) : RenderLayer.getEntityCutoutNoCull(texture));
            emit(vertex, position, normal, left, top, 0, 0);
            emit(vertex, position, normal, left, bottom, 0, 1);
            emit(vertex, position, normal, right, bottom, 1, 1);
            emit(vertex, position, normal, right, top, 1, 0);
        }
        if (showLocal) {
            matrices.translate(0, 0, 0.001);
            position = matrices.peek().getPositionMatrix();
            var vertex = consumers.getBuffer(city ? RenderLayer.getEntityCutout(local.texture()) : RenderLayer.getEntityCutoutNoCull(local.texture()));
            float x0 = left + screen.width() * local.x(), x1 = x0 + screen.width() * local.width();
            float y0 = top - screen.height() * local.y(), y1 = y0 - screen.height() * local.height() * local.videoFraction();
            emit(vertex, position, normal, x0, y0, 0, 0);
            emit(vertex, position, normal, x0, y1, 0, local.videoFraction());
            emit(vertex, position, normal, x1, y1, 1, local.videoFraction());
            emit(vertex, position, normal, x1, y0, 1, 0);
        }
        matrices.pop();
    }

    private static void emit(VertexConsumer vertex, Matrix4f position, Matrix3f normal, float x, float y, float u, float v) {
        vertex.vertex(position, x, y, 0).color(255, 255, 255, 255).texture(u, v)
                .overlay(OverlayTexture.DEFAULT_UV).light(0xf000f0).normal(normal, 0, 0, 1).next();
    }

    @Override
    public boolean rendersOutsideBoundingBox(T screen) { return true; }
    @Override
    public int getRenderDistance() { return 160; }
}
