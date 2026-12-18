package cn.lccuc.builder;

import cn.lccuc.Lccuc;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Loaded only on server start. Never serialize this object into a game packet. */
final class StudioConfig {
    String baseUrl="https://api.openai.com/v1", apiKey="";
    List<String> models=new ArrayList<>();
    int timeoutSeconds=90, blocksPerTick=512;
    boolean webEnabled=false;
    int webPort=18769;
    String webToken="";

    static StudioConfig load() {
        Path path=FabricLoader.getInstance().getConfigDir().resolve("lccuc-builder.json");
        try {
            if (!Files.exists(path)) {
                Files.createDirectories(path.getParent());
                var config=new StudioConfig();
                config.webToken=UUID.randomUUID().toString();
                Files.writeString(path,new GsonBuilder().setPrettyPrinting().create().toJson(config),StandardOpenOption.CREATE_NEW);
            }
            var cfg=Studio.JSON.fromJson(Files.readString(path),StudioConfig.class);
            if(cfg.models==null || cfg.baseUrl==null || cfg.blocksPerTick<1 || cfg.models.contains(null)) throw new IllegalArgumentException();
            return cfg;
        } catch(Exception ex) {
            Lccuc.LOGGER.warn("无法读取 {}，建筑工坊将使用本地规则",path);
            return new StudioConfig();
        }
    }
    Studio planner() {
        String url=baseUrl.strip().replaceAll("/+$","");
        if (!url.isEmpty() && !url.endsWith("/chat/completions")) url+="/chat/completions";
        return new Studio(url,apiKey,String.join(",",models),timeoutSeconds);
    }
    StudioWeb startWeb(Studio studio) {
        if (!webEnabled) return null;
        try {
            if (webToken==null || !webToken.matches("[a-zA-Z0-9_-]{16,}")) throw new IllegalArgumentException();
            var drafts=Collections.synchronizedMap(new LinkedHashMap<UUID,Studio.Draft>());
            return new StudioWeb(webPort,true,"服务端预览",new int[]{0,64,0},new int[]{40,83,28},studio.models,body -> {
                try {
                    var r=Studio.JSON.fromJson(body,Studio.Request.class);
                    if (!"preview".equals(r.action())) throw new IllegalArgumentException("请在游戏内施工");
                    var prev=r.revision()==null?null:drafts.get(UUID.fromString(r.revision()));
                    var d=studio.generate(r,prev);
                    synchronized(drafts) {
                        drafts.put(d.id(),d);
                        while(drafts.size()>3) drafts.remove(drafts.keySet().iterator().next());
                    }
                    return CompletableFuture.completedFuture(d.response());
                } catch(Exception e) {
                    String msg=e instanceof IllegalArgumentException?e.getMessage():"生成失败";
                    return CompletableFuture.completedFuture(Studio.JSON.toJson(Map.of("error",Objects.toString(msg,"参数错误"))));
                }
            },webToken);
        } catch(Exception ex) {
            Lccuc.LOGGER.warn("无法启动建筑预览站，请检查 webPort 和 webToken");
            return null;
        }
    }
}
