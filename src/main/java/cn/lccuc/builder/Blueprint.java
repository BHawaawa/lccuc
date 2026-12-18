package cn.lccuc.builder;

import java.util.Base64;
import java.util.List;

/** The editor and the world writer consume the same Y/Z/X ordered volume. */
public final class Blueprint {
    public static final List<String> TYPES = List.of("铁路车站", "地铁车站", "办公楼", "居民楼", "商场");
    public static final List<String> MATERIALS = List.of("air", "smooth_quartz", "light_gray_concrete", "polished_deepslate",
            "light_blue_stained_glass", "cyan_concrete", "sea_lantern", "stripped_spruce_wood", "oak_planks", "moss_block",
            "lime_terracotta", "yellow_concrete", "bricks", "red_concrete", "blue_concrete", "black_concrete", "sandstone",
            "stone_bricks", "green_concrete", "orange_concrete", "purple_concrete", "gray_concrete", "white_concrete");
    public record Site(int x, int y, int z, int w, int h, int d) {
        public static Site between(int[] a, int[] b) {
            for (int[] p : List.of(a,b)) {
                if (p.length != 3 || Math.abs((long)p[0]) > 29999984 || Math.abs((long)p[2]) > 29999984
                        || p[1] < -2048 || p[1] > 2047) throw new IllegalArgumentException("坐标超出范围");
            }
            int w = Math.abs(a[0]-b[0])+1, h = Math.abs(a[1]-b[1])+1, d = Math.abs(a[2]-b[2])+1;
            long area=(long)w*d;
            long budget=Math.min(Integer.MAX_VALUE-8L,Runtime.getRuntime().maxMemory()/12);
            if (area>budget/h) throw new IllegalArgumentException("选区需要的内存超过当前 JVM 预算，请分区设计或增加内存");
            return new Site(Math.min(a[0],b[0]), Math.min(a[1],b[1]), Math.min(a[2],b[2]), w,h,d);
        }
    }
    public record Detail(int x,int y,int z,int x2,int y2,int z2,String block) { }
    public record Design(int floors, String wall, String accent, boolean trees, boolean skylight, boolean canopy,
                         boolean glass, boolean clock, int setback, List<Detail> details) { }
    public final Site site;
    public final Design design;
    public final byte[] cells;
    public int count, height;
    private final int w, d, mid, wall, accent;
    private static final int WHITE=1, PAVING=2, DARK=3, GLASS=4, LIGHT=6, LOG=7, WOOD=8, LEAF=9, GOLD=11;

    public Blueprint(Site site, String type, Design design) {
        this.site = site;
        this.design = design;
        w = site.w; d = site.d; mid = w/2;
        cells = new byte[w*d*site.h];
        wall = MATERIALS.indexOf(design.wall);
        accent = MATERIALS.indexOf(design.accent);
        fill(0,0,0,w-1,0,d-1,PAVING);
        for (int x=0;x<w;x++) for (int z=0;z<d;z++) {
            if (x==0 || x==w-1 || z==0 || z==d-1) put(x,0,z,DARK);
            else if (Math.abs(x-mid)<=2 || z%5==0) put(x,0,z,WHITE);
        }
        boolean compact=w<15 || d<15 || site.h<8;
        if (compact) compact(type);
        else if (type.endsWith("车站")) station(type.equals("地铁车站"));
        else tower(type);
        if (!compact && design.trees) {
            tree(2,d-3); tree(w-3,d-3);
            if (w>=33) { tree(8,d-3); tree(w-9,d-3); }
        }
        if (design.details.size()>64) throw new IllegalArgumentException("局部结构过多，最多 64 组");
        for (Detail v:design.details) {
            if (v==null || v.block==null || !MATERIALS.contains(v.block) || v.x<0 || v.y<1 || v.z<0 || v.x2>=w
                    || v.y2>=site.h || v.z2>=d || v.x>v.x2 || v.y>v.y2 || v.z>v.z2)
                throw new IllegalArgumentException("局部结构材料无效或超出选区，请调整设计");
            fill(v.x,v.y,v.z,v.x2,v.y2,v.z2,MATERIALS.indexOf(v.block));
        }
        for (int i=0;i<cells.length;i++) if (cells[i]!=0) { count++; height=i/(w*d)+1; }
    }

    // Narrow plots use the available footprint, including one-layer selections.
    private void compact(String type) {
        int roof=Math.min(site.h-1,4*design.floors);
        if (roof==0) return;
        boolean station=type.endsWith("车站");
        for (int x=0;x<w;x++) for(int z=0;z<d;z++) {
            boolean edge=x==0 || x==w-1 || z==0 || z==d-1;
            boolean corner=(x==0 || x==w-1) && (z==0 || z==d-1);
            for(int y=1;y<roof;y++) {
                if(y%4==0) put(x,y,z,wall);
                else if (edge && !(x==mid && z==d-1 && y<=3) && (!station || corner || z==0))
                    put(x,y,z,corner?wall:y%4==1?accent:design.glass?GLASS:wall);
            }
            put(x,roof,z,edge?accent:design.skylight?GLASS:wall);
        }
        if (d>=7 && w>=4) stairs(1,1);
    }

    public String encoded() { return Base64.getEncoder().encodeToString(cells); }
    private void put(int x,int y,int z,int id) {
        if (x<0 || x>=w || z<0 || z>=d || y<0 || y>=site.h) throw new IllegalArgumentException("建筑超出选区，请增大范围");
        cells[(y*d+z)*w+x]=(byte)id;
    }
    private void fill(int x,int y,int z,int x2,int y2,int z2,int id) {
        for (int j=y;j<=y2;j++) for (int k=z;k<=z2;k++) for (int i=x;i<=x2;i++) put(i,j,k,id);
    }
    private void tree(int x,int z) {
        fill(x-1,1,z-1,x+1,1,z+1,LEAF);
        fill(x,1,z,x,4,z,LOG);
        for (int a=-2;a<=2;a++) for (int b=-2;b<=2;b++) for (int y=4;y<=6;y++) {
            int r=a*a+b*b+(y-5)*(y-5)*3;
            if (r<=6) put(x+a,y,z+b,(a+b+y)%4==0?10:LEAF);
        }
    }
    private void station(boolean metro) {
        int back = Math.max(4,d/3), front = d-6, inset=2+design.setback;
        int roof = Math.min(site.h-2, (metro?5:7)+4*(design.floors-1));
        int rise = Math.min(site.h-1-roof, Math.min(4,w/9));
        // Track beds stay clear of the concourse and run along X.
        for (int z=1;z<=back-2;z+=4) for (int x=0;x<w;x++) {
            put(x,0,z,x%2==0?LOG:DARK); put(x,0,z+1,DARK);
        }
        fill(0,0,back-1,w-1,0,back-1,GOLD);
        if (!metro && back>=7) {
            fill(0,5,back-5,w-1,5,back-2,wall);
            for (int x=2;x<w;x+=6) fill(x,1,back-2,x,4,back-2,DARK);
        }
        for (int y=1;y<roof;y++) {
            for (int x=inset;x<w-inset;x++) {
                int offset=Math.abs(x-mid);
                if (offset<=(w>=29?3:1) && y<=3) continue;
                int id=offset%5==0 || x==inset || x==w-inset-1?wall:y==1 || y%5==0?accent:design.glass||y%4==2?GLASS:wall;
                put(x,y,front,id); put(x,y,back,id);
            }
            for (int z=back;z<=front;z++) for (int x:new int[]{inset,w-inset-1})
                put(x,y,z,z%4==0?wall:y%5==0?accent:design.glass?GLASS:wall);
        }
        for (int x=inset+2;x<w-inset-1;x+=5) {
            if (Math.abs(x-mid)>3) fill(x,1,front-2,x+1,1,front-2,WOOD);
            put(x,roof-1,front-1,LIGHT);
        }
        for (int x=inset-2;x<w-inset+2;x++) {
            int level = roof + Math.max(0,rise-Math.abs(x-mid)/3);
            for (int z=back-1;z<=front+1;z++) {
                if (z==front || z==back) fill(x,roof,z,x,level-1,z,Math.abs(x-mid)%4==0?wall:GLASS);
                boolean window = design.skylight && z>back && z<front && x%6>=2 && x%6<=4;
                put(x,level,z,window?GLASS:wall);
                if (z==front+1 || z==back-1) put(x,level-1,z,accent);
            }
        }
        if (design.canopy) {
            fill(inset-1,4,front+1,w-inset,4,front+3,wall);
            fill(inset-1,4,front+3,w-inset,4,front+3,accent);
            for (int x=mid-4;x>=inset;x-=6) for (int col:new int[]{x,2*mid-x}) {
                fill(col,1,front+2,col,3,front+2,DARK); put(col,4,front+2,LIGHT);
            }
        }
        if (metro) {
            fill(mid-2,5,front+2,mid+2,7,front+2,accent);
            for (int i=-1;i<=1;i++) put(mid+i,6,front+2,LIGHT);
        } else if (design.clock && roof+rise>=10) {
            int cy=roof+rise-3;
            for (int i=-3;i<=3;i++) for(int j=-3;j<=3;j++) if(i*i+j*j<=11)
                put(mid+i,cy+j,front+2,i*i+j*j>=6?DARK:(i==0 && j>=0 || j==0 && i>0)?15:WHITE);
        }
        for (int i=1;i<design.floors;i++) fill(inset+1,4*i,back+1,w-inset-2,4*i,front-1,wall);
        stairs(inset+1,back+1);
    }

    private void tower(String type) {
        boolean mall=type.equals("商场"), homes=type.equals("居民楼");
        int left=2+design.setback, right=w-left-1, front=d-6, back=2;
        for (int f=0;f<design.floors;f++) {
            int y=f*4;
            fill(left-1,y+4,back-1,right+1,y+4,front+1,wall);
            for (int i=left;i<=right;i++) for (int z=back;z<=front;z++) {
                boolean facade=z==back || z==front;
                if (!facade && i!=left && i!=right) {
                    if (i%5==0 && z%5==0) put(i,y+4,z,LIGHT);
                    if (mall && i%6==0 && Math.abs(i-mid)>2 && z>back+4 && z<front-2) put(i,y+1,z,WOOD);
                    if (homes && Math.abs(i-mid)==2 && Math.abs(z-(back+front)/2)>1) fill(i,y+1,z,i,y+3,z,wall);
                    continue;
                }
                if (z==front && f==0 && Math.abs(i-mid)<=(mall?2:1)) continue;
                boolean pillar=(facade?i-left:z-back)%4==0 || facade && (i==left||i==right);
                fill(i,y+1,z,i,y+3,z,pillar?wall:GLASS);
                if (!pillar && (!design.glass || homes)) put(i,y+1,z,accent);
                if (!design.glass) put(i,y+3,z,wall);
                if (homes && f>0 && z==front && !pillar) put(i,y+1,front+1,accent);
            }
            if (mall || f%3==2) fill(left-1,y+4,front+1,right+1,y+4,front+1,accent);
        }
        int top=design.floors*4;
        if (design.skylight) fill(mid-1,top,back+2,mid+1,top,front-2,GLASS);
        if (design.canopy) fill(mid-3,4,front+2,mid+3,4,front+3,accent);
        if (!homes) fill(left+1,top+1,back+1,left+3,top+1,back+3,DARK);
        stairs(left+1,back+1);
    }

    private void stairs(int x,int z) {
        for (int f=0;f<design.floors-1;f++) for (int i=0;i<4;i++) {
            int y=f*4+i+1;
            fill(x,y+1,z+i,x,y+3,z+i,0);
            put(x,y,z+i,WOOD);
        }
    }
}
