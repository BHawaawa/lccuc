package cn.lccuc.mixin;

import cn.lccuc.mtr.ServiceState;
import org.spongepowered.asm.mixin.*;
import org.spongepowered.asm.mixin.injection.*;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.mtr.core.serializer.ReaderBase;
import org.mtr.core.serializer.WriterBase;

@Pseudo
@Mixin(targets = {"org.mtr.core.data.Depot", "org.mtr.core.data.Siding"}, remap = false)
abstract class MtrServiceMixin implements ServiceState {
    @Unique private String lccuc$settings = "";
    @Unique private Object lccuc$session;
    public String lccuc$config() { return lccuc$settings; }
    public void lccuc$config(String value) { lccuc$settings = value; }
    public Object lccuc$runtime() { return lccuc$session; }
    public void lccuc$runtime(Object value) { lccuc$session = value; }

    @Inject(method = "<init>(Lorg/mtr/core/serializer/ReaderBase;Lorg/mtr/core/data/Data;)V", at = @At("RETURN"))
    private void lccuc$read(ReaderBase reader, @Coerce Object data, CallbackInfo ci) {
        lccuc$settings = reader.getString("lccucService", "");
    }

    @Inject(method = "serializeFullData", at = @At("RETURN"))
    private void lccuc$write(WriterBase writer, CallbackInfo ci) {
        if (!lccuc$settings.isEmpty()) writer.writeString("lccucService", lccuc$settings);
    }
}
