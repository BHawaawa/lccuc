package cn.lccuc.client.builder;

import cn.lccuc.builder.Blueprint;
import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.fabric.api.client.rendering.v1.WorldRenderContext;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gl.VertexBuffer;
import net.minecraft.client.render.*;
import net.minecraft.client.texture.Sprite;
import net.minecraft.client.texture.SpriteAtlasTexture;
import net.minecraft.registry.Registries;
import net.minecraft.util.Identifier;
import org.joml.Matrix4f;
import java.util.ArrayList;

/** Local mesh, in site-relative coordinates. No client or server world mutations. */
final class GhostMesh implements AutoCloseable {
    // Cube corner bits X,Y,Z. Faces are wound outwards.
    private static final int[][] FACES={{0,4,6,2},{5,1,3,7},{0,1,5,4},{6,7,3,2},{1,0,2,3},{4,5,7,6}};
    private static final int[] LIGHT={172,172,132,255,211,211};
    private final ArrayList<VertexBuffer> parts=new ArrayList<>();
    private final BufferBuilder buffer=new BufferBuilder(262144);
    private final Blueprint plan;
    private final Sprite[] sprites=new Sprite[Blueprint.MATERIALS.size()];
    private int cursor;
    GhostMesh(Blueprint plan) {
        this.plan=plan;
        var models=MinecraftClient.getInstance().getBlockRenderManager().getModels();
        for(int i=1;i<sprites.length;i++) sprites[i]=models.getModelParticleSprite(Registries.BLOCK.get(new Identifier(Blueprint.MATERIALS.get(i))).getDefaultState());
    }
    private void build() {
        int w=plan.site.w(),d=plan.site.d(),plane=w*d,end=plan.height*plane;
        if(cursor>=end) return;
        int faces=0,work=65536;
        buffer.begin(VertexFormat.DrawMode.QUADS,VertexFormats.POSITION_COLOR_TEXTURE);
        while(cursor<end && work-->0 && faces<16384) {
            int i=cursor++,id=plan.cells[i]; if(id==0) continue;
            int x=i%w,y=i/plane,z=i/w%d;
            Sprite sprite=sprites[id];
            for(int f=0;f<6;f++) {
                int n=switch(f) {
                    case 0 -> x==0?-1:i-1;
                    case 1 -> x==w-1?-1:i+1;
                    case 2 -> y==0?-1:i-plane;
                    case 3 -> y==plan.height-1?-1:i+plane;
                    case 4 -> z==0?-1:i-w;
                    default -> z==d-1?-1:i+w;
                };
                if(n>=0 && plan.cells[n]!=0 && (plan.cells[n]!=4 || id==4)) continue;
                int light=LIGHT[f];
                for(int k=0;k<4;k++) {
                    int v=FACES[f][k];
                    buffer.vertex(x+(v&1),y+((v>>1)&1),z+(v>>2)).color(light*9/10,light,light,id==4?124:222)
                            .texture(k==0 || k==3?sprite.getMinU():sprite.getMaxU(),k<2?sprite.getMaxV():sprite.getMinV()).next();
                }
                faces++;
            }
        }
        var data=buffer.endNullable();
        if(data!=null) {
            var part=new VertexBuffer(VertexBuffer.Usage.STATIC);
            part.bind(); part.upload(data); VertexBuffer.unbind(); parts.add(part);
        }
    }
    boolean ready() { return cursor>=plan.height*plan.site.w()*plan.site.d(); }
    void draw(WorldRenderContext context) {
        build();
        var s=plan.site; var eye=context.camera().getPos();
        var matrix=new Matrix4f(context.matrixStack().peek().getPositionMatrix()).translate((float)(s.x()-eye.x),(float)(s.y()-eye.y),(float)(s.z()-eye.z));
        RenderSystem.enableDepthTest(); RenderSystem.enableCull(); RenderSystem.enableBlend(); RenderSystem.defaultBlendFunc();
        RenderSystem.setShaderTexture(0,SpriteAtlasTexture.BLOCK_ATLAS_TEXTURE);
        try {
            for(var part:parts) {
                part.bind(); part.draw(matrix,context.projectionMatrix(),GameRenderer.getPositionColorTexProgram());
            }
        } finally { VertexBuffer.unbind(); RenderSystem.disableBlend(); }
    }
    @Override public void close() { parts.forEach(VertexBuffer::close); parts.clear(); }
}
