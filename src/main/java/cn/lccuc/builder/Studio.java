package cn.lccuc.builder;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.regex.Pattern;
import static cn.lccuc.builder.Blueprint.*;

public final class Studio {
    public static final Gson JSON = new Gson();
    public static final String LOCAL = "本地规则";
    public record Request(String action, String revision, String type, String model, int[] a, int[] b, String prompt) { }
    public record Turn(String prompt, String reply) { }
    // Only the recipe crosses the game network, even for multi-million block sites.
    public record Preview(UUID revision,String type,String model,Site site,Design design,List<Turn> history,int checksum) {
        public Blueprint rebuild() {
            Site checked=Site.between(new int[]{site.x(),site.y(),site.z()},
                    new int[]{site.x()+site.w()-1,site.y()+site.h()-1,site.z()+site.d()-1});
            if (!site.equals(checked) || !TYPES.contains(type) || design.floors()<1 || design.floors()>Math.max(1,site.h()/4)
                    || design.setback()<0 || design.setback()>2 || MATERIALS.indexOf(design.wall())<1 || MATERIALS.indexOf(design.accent())<1)
                throw new IllegalArgumentException("预览参数无效");
            var plan=new Blueprint(site,type,design);
            if (Arrays.hashCode(plan.cells)!=checksum) throw new IllegalArgumentException("预览校验失败，请同步模组版本");
            return plan;
        }
    }
    public record Draft(UUID id, String type, String model, Blueprint plan, List<Turn> history) {
        public String packet() {
            return JSON.toJson(new Preview(id,type,model,plan.site,plan.design,history,Arrays.hashCode(plan.cells)));
        }
        public String response() {
            return JSON.toJson(Map.of("revision",id,"type",type,"model",model,"site",plan.site,"height",plan.height,
                    "count",plan.count,"cells",plan.encoded(),"design",plan.design,"history",history));
        }
    }

    private final String url, key;
    private final int timeout;
    public final List<String> models;
    private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
    private static final Pattern FLOORS = Pattern.compile("(\\d+|[一二两三四五六七八九十])\\s*[层楼]");
    private static final List<String> COLORS = List.of("青","蓝","红","橙","黄","紫","绿","黑","白","灰");
    private static final List<Integer> IDS = List.of(5,14,13,19,11,20,18,15,22,21);

    public Studio(String url, String key, String models) {
        this(url,key,models,90);
    }
    public Studio(String url,String key,String models,int timeout) {
        this.timeout=Math.max(1,timeout);
        this.url=url; this.key=key;
        var choices=new ArrayList<String>();
        if (url!=null && !url.isBlank() && models!=null) Arrays.stream(models.split(",")).map(String::strip)
                .filter(s -> !s.isEmpty() && s.length()<=96 && !s.equals(LOCAL)).distinct().limit(12).forEach(choices::add);
        choices.add(LOCAL);
        this.models=List.copyOf(choices);
    }

    public Draft generate(Request r, Draft previous) {
        if (r.type==null || !TYPES.contains(r.type) || r.model==null || !models.contains(r.model) || r.a==null || r.b==null
                || r.prompt==null || r.prompt.length()>600) throw new IllegalArgumentException("请检查类型、模型、坐标和需求（限 600 字）");
        Site site=Site.between(r.a,r.b);
        if (r.revision!=null && !r.revision.isBlank() && (previous==null || !previous.id.toString().equals(r.revision)))
            throw new IllegalArgumentException("预览已过期，请重新打开工坊");
        boolean station=r.type.endsWith("车站"), homes=r.type.equals("居民楼");
        int max=Math.max(1, (site.h()-(station?4:2))/4);
        if (station && site.d()<18) max=1;
        boolean revise=previous!=null && previous.type.equals(r.type) && previous.id.toString().equals(r.revision);
        Design base=revise?previous.plan.design:new Design(station?1:Math.min(max, r.type.equals("商场")?2:5),
                homes?"bricks":"smooth_quartz",homes?"oak_planks":"cyan_concrete",true,true,true,true,true,0,List.of());
        var turns=new ArrayList<Turn>();
        if (revise) turns.addAll(previous.history);
        Design proposed=r.model.equals(LOCAL)?rules(r.prompt,base):ask(r,site,max,base,turns);
        if (proposed==null || MATERIALS.indexOf(Objects.toString(proposed.wall(),""))<1
                || MATERIALS.indexOf(Objects.toString(proposed.accent(),""))<1 || proposed.floors()<1
                || proposed.setback()<0 || proposed.setback()>2) throw new IllegalArgumentException("模型方案参数无效，请重新生成");
        Design design=new Design(Math.min(proposed.floors(),max),proposed.wall(),proposed.accent(),proposed.trees(),
                proposed.skylight(),proposed.canopy(),proposed.glass(),proposed.clock(),proposed.setback(),proposed.details());
        var plan=new Blueprint(site,r.type,design);
        String summary=(design.floors()<proposed.floors()?"选区限制，已调整为 ":"")+design.floors()+" 层"+r.type
                +"，"+plan.count+" 个方块。"+ (design.glass()?"玻璃幕墙":"窄窗立面")
                +(design.skylight()?"、采光天窗":"")+(design.canopy()?"、入口雨棚":"")+(design.trees()?"、广场绿化":"")+"。";
        if (site.w()<15 || site.d()<15 || site.h()<8) summary="紧凑方案 · "+r.type+"，高 "+plan.height+" 格，"+plan.count+" 个方块。";
        if (!design.details().isEmpty()) summary+="包含 "+design.details().size()+" 组定制结构。";
        if (revise && Arrays.equals(previous.plan.cells,plan.cells) && previous.plan.site.equals(site))
            summary="方案未变化。"+(LOCAL.equals(r.model)?"本地规则可调整层数、颜色、木质外墙、天窗、雨棚和绿化。":"请换个说法或调整选区。")+summary;
        turns.add(new Turn(r.prompt.isBlank()?"生成"+r.type:r.prompt,summary));
        if (turns.size()>8) turns.remove(0);
        return new Draft(UUID.randomUUID(),r.type,r.model,plan,List.copyOf(turns));
    }

    private static boolean toggle(String text,String feature,boolean fallback) {
        var match=Pattern.compile("(不要|取消|去掉|去除|移除|关闭|删掉|删除|无|不加|不用|减少)?(?:所有|入口|屋顶|广场|的|一些|了|更多|大|玻璃|\\s)*(?:"+feature+")").matcher(text);
        while(match.find()) fallback=match.group(1)==null;
        return fallback;
    }
    private static Design rules(String text,Design b) {
        int floors=b.floors();
        var m=FLOORS.matcher(text);
        if (m.find()) {
            String n=m.group(1).replace('两','二');
            int value=" 一二三四五六七八九十".indexOf(n);
            if (value<0) value=n.length()>3?999:Integer.parseInt(n);
            String prefix=text.substring(0,m.start());
            floors=prefix.matches(".*(增加|加|加高|增高)")?floors+value:prefix.matches(".*(减|减少|去掉|降低)")?Math.max(1,floors-value):value;
        } else if(text.contains("更高")||text.contains("加高")) floors++;
        String color=b.accent(), wall=b.wall();
        for(int i=0;i<COLORS.size();i++) if(text.contains(COLORS.get(i)+"色")) {
            color=MATERIALS.get(IDS.get(i));
            if (text.contains(COLORS.get(i)+"色外墙")) wall=color;
            break;
        }
        if(text.contains("木质")||text.contains("木制")) wall="oak_planks";
        if(text.contains("红砖")) wall="bricks";
        if(text.contains("石英")||text.contains("现代")) wall="smooth_quartz";
        return new Design(floors,wall,color,toggle(text,"绿化|树木|树",b.trees()),toggle(text,"天窗",b.skylight()),
                toggle(text,"雨棚|遮阳棚",b.canopy()),toggle(text,"玻璃幕墙|大窗|落地窗",b.glass()),toggle(text,"钟",b.clock()),
                text.contains("缩窄")?2:text.contains("加宽")?0:b.setback(),b.details());
    }

    private Design ask(Request r,Site site,int max,Design base,List<Turn> turns) {
        String instructions="你是方块建筑设计师。只输出与以下当前方案字段一致的完整 JSON，未提及的字段保留。当前方案："+JSON.toJson(base)
                +"。类型："+r.type+"，宽高深："+site.w()+","+site.h()+","+site.d()+"。floors 1 到 "+max
                +"，setback 为左右额外退距 0 到 2，glass 为大窗，clock 为铁路车站大钟，trees 为绿化，skylight 为天窗，canopy 为雨棚。wall 和 accent 必须从以下方块选择："
                +MATERIALS.subList(1,MATERIALS.size())
                +"。details 为最多 64 个局部填充长方体，可定制立柱、侧翼、室内与屋顶，例 [{\"x\":2,\"y\":1,\"z\":2,\"x2\":2,\"y2\":3,\"z2\":2,\"block\":\"sea_lantern\"}]。"
                +"两角均包含，整数 0≤x≤x2<宽，1≤y≤y2<高，0≤z≤z2<深。block 限上述材料或 air。正门位于 x=宽/2、z=深-6。楼房屋面 y=4*层数。";
        var messages=new ArrayList<Map<String,String>>();
        messages.add(Map.of("role","system","content",instructions));
        for (Turn turn:turns) {
            messages.add(Map.of("role","user","content",turn.prompt));
            messages.add(Map.of("role","assistant","content",turn.reply));
        }
        messages.add(Map.of("role","user","content",r.prompt.isBlank()?"生成默认方案":r.prompt));
        try {
            var builder=HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofSeconds(timeout)).header("Content-Type","application/json");
            if (key!=null && !key.isBlank()) builder.header("Authorization","Bearer "+key);
            var request=builder.POST(HttpRequest.BodyPublishers.ofString(JSON.toJson(Map.of("model",r.model,"messages",messages,"stream",false)))).build();
            var response=HTTP.send(request,HttpResponse.BodyHandlers.ofString());
            if (response.statusCode()!=200 || response.body().length()>262144) throw new IllegalStateException();
            String content=JsonParser.parseString(response.body()).getAsJsonObject().getAsJsonArray("choices").get(0)
                    .getAsJsonObject().getAsJsonObject("message").get("content").getAsString();
            var obj=JsonParser.parseString(content.substring(content.indexOf('{'),content.lastIndexOf('}')+1)).getAsJsonObject();
            for (var entry:JSON.toJsonTree(base).getAsJsonObject().entrySet())
                if (!obj.has(entry.getKey())) obj.add(entry.getKey(),entry.getValue());
            for (var field:Design.class.getRecordComponents()) {
                var v=obj.get(field.getName());
                if (v==null || v.isJsonNull() || field.getType()==boolean.class && (!v.isJsonPrimitive() || !v.getAsJsonPrimitive().isBoolean()))
                    throw new IllegalStateException();
            }
            return JSON.fromJson(obj,Design.class);
        } catch (Exception e) {
            if (e instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new IllegalArgumentException("模型连接失败或返回格式错误，请检查服务端配置或切换本地规则");
        }
    }
}
