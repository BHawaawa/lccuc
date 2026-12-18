import cn.lccuc.builder.Studio;
import cn.lccuc.builder.StudioWeb;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicReference;

/** Preview-only harness. No Minecraft classes or world access. */
public class StudioDemo {
    public static void main(String[] args) throws Exception {
        var planner=new Studio(null,null,null);
        var draft=new AtomicReference<Studio.Draft>();
        var web=new StudioWeb(Integer.parseInt(args[0]),true,"本地预览",new int[]{120,64,-96},new int[]{160,83,-68},planner.models,body -> {
            try {
                var request=Studio.JSON.fromJson(body,Studio.Request.class);
                if (!"preview".equals(request.action())) throw new IllegalArgumentException("本地预览不能写入世界，请在游戏内使用 /lccuc_build");
                var next=planner.generate(request,draft.get());
                draft.set(next);
                return CompletableFuture.completedFuture(next.response());
            } catch (Exception e) {
                return CompletableFuture.completedFuture(Studio.JSON.toJson(Map.of("error",String.valueOf(e.getMessage()))));
            }
        });
        System.out.println(web.url());
    }
}
