package cn.lccuc.builder;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;

/** Loopback only. A game session is reachable only from its own page, with a fresh fragment token. */
public final class StudioWeb implements AutoCloseable {
    private static final Set<String> FILES=Set.of("index.html","studio.css","studio.js","scene.js","three.module.min.js","OrbitControls.js","lucide.min.js");
    private final HttpServer server;
    private final String token, origin, initial;
    private final Function<String,CompletableFuture<String>> send;
    private final ExecutorService pool=Executors.newFixedThreadPool(4,r -> {Thread t=new Thread(r,"lccuc-studio"); t.setDaemon(true); return t;});

    public StudioWeb(int port,boolean demo,String dimension,int[] a,int[] b,List<String> models,Function<String,CompletableFuture<String>> send) throws IOException {
        this(port,demo,dimension,a,b,models,send,demo?"demo":UUID.randomUUID().toString());
    }
    StudioWeb(int port,boolean demo,String dimension,int[] a,int[] b,List<String> models,Function<String,CompletableFuture<String>> send,String access) throws IOException {
        this.send=send;
        initial=Studio.JSON.toJson(Map.of("demo",demo,"dimension",dimension,"a",a,"b",b,"models",models,"types",Blueprint.TYPES,"materials",Blueprint.MATERIALS));
        server=HttpServer.create(new InetSocketAddress("127.0.0.1",port),8);
        token=access;
        origin="http://127.0.0.1:"+server.getAddress().getPort();
        server.createContext("/",this::handle);
        server.setExecutor(pool);
        server.start();
    }
    public String url() { return origin+"/#"+token; }
    public void close() { server.stop(0); pool.shutdownNow(); }

    private void handle(HttpExchange e) throws IOException {
        try(e) {
            var headers=e.getResponseHeaders();
            headers.set("Cache-Control","no-store");
            headers.set("X-Content-Type-Options","nosniff");
            headers.set("Content-Security-Policy","default-src 'self'; img-src 'self' data:; style-src 'self' 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'; object-src 'none'");
            String file=e.getRequestURI().getPath().substring(1);
            if (file.isEmpty()) file="index.html";
            if (!origin.equals("http://"+e.getRequestHeaders().getFirst("Host"))) { e.sendResponseHeaders(403,-1); return; }
            byte[] bytes;
            if (file.equals("api") && e.getRequestMethod().equals("POST")) {
                if (!origin.equals(e.getRequestHeaders().getFirst("Origin")) || !("Bearer "+token).equals(e.getRequestHeaders().getFirst("Authorization"))) {
                    e.sendResponseHeaders(403,-1); return;
                }
                headers.set("Content-Type","application/json; charset=utf-8");
                byte[] body=e.getRequestBody().readNBytes(6001);
                if (body.length>6000) {e.sendResponseHeaders(413,-1); return;}
                String json;
                try { json=body.length==0?initial:send.apply(new String(body,StandardCharsets.UTF_8)).get(65,TimeUnit.SECONDS); }
                catch(Exception error) { json=Studio.JSON.toJson(Map.of("error","连接超时，请回到游戏核对结果")); }
                bytes=json.getBytes(StandardCharsets.UTF_8);
            } else if (FILES.contains(file) && e.getRequestMethod().equals("GET")) {
                headers.set("Content-Type",(file.endsWith(".js")?"text/javascript":file.endsWith(".css")?"text/css":"text/html")+"; charset=utf-8");
                try(var stream=StudioWeb.class.getResourceAsStream("/lccuc-studio/"+file)) {
                    if(stream==null) {e.sendResponseHeaders(404,-1); return;}
                    bytes=stream.readAllBytes();
                }
            } else {e.sendResponseHeaders(404,-1); return;}
            e.sendResponseHeaders(200,bytes.length);
            e.getResponseBody().write(bytes);
        }
    }
}
