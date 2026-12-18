package cn.lccuc.browser;

public enum BrowserQuality {
    LOW("流畅", 640, 360, 4, 45),
    MEDIUM("均衡", 960, 540, 8, 65),
    HIGH("高清", 1280, 720, 15, 85);
    public final String label;
    public final int width, height, fps, jpeg;
    BrowserQuality(String label, int width, int height, int fps, int jpeg) {
        this.label = label; this.width = width; this.height = height; this.fps = fps; this.jpeg = jpeg;
    }
    public static BrowserQuality byId(int id) { return id >= 0 && id < values().length ? values()[id] : MEDIUM; }
}
