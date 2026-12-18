package cn.lccuc.mtr;

/** Stored on the actual MTR object, so worlds and dimensions never share settings. */
public interface ServiceState {
    String lccuc$config();
    void lccuc$config(String value);
    Object lccuc$runtime();
    void lccuc$runtime(Object value);
}
