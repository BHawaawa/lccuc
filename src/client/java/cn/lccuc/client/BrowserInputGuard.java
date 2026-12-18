package cn.lccuc.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import org.lwjgl.glfw.GLFW;

/** Drain GUI clicks and wait for physical release before returning control to the world. */
public final class BrowserInputGuard {
    private static boolean armed;
    private static int releasedTicks;
    public static void arm() { armed = true; releasedTicks = 0; drain(); }
    private static void drain(KeyBinding key) { key.setPressed(false); while (key.wasPressed()) {} }
    private static void drain() {
        var options = MinecraftClient.getInstance().options;
        drain(options.useKey); drain(options.attackKey);
    }
    public static void tick() {
        if (!armed) return;
        drain();
        long window = MinecraftClient.getInstance().getWindow().getHandle();
        boolean held = GLFW.glfwGetMouseButton(window, GLFW.GLFW_MOUSE_BUTTON_LEFT) == GLFW.GLFW_PRESS
                || GLFW.glfwGetMouseButton(window, GLFW.GLFW_MOUSE_BUTTON_RIGHT) == GLFW.GLFW_PRESS;
        if (held) releasedTicks = 0;
        else if (++releasedTicks >= 2) armed = false;
    }
    public static boolean blockUse() { if (armed) drain(); return armed; }
    public static boolean blockAttack() { return blockUse(); }
    private BrowserInputGuard() {}
}
