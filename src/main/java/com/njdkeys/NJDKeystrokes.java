package com.example.njdkeys;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.util.Properties;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.ChatComponentText;
import net.minecraftforge.client.event.RenderGameOverlayEvent;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.client.registry.ClientRegistry;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.Mod.EventHandler;
import net.minecraftforge.fml.common.event.FMLInitializationEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.InputEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.lwjgl.input.Keyboard;
import org.lwjgl.input.Mouse;

/**
 * No Jump Delay + keystrokes overlay (Forge 1.8.9).
 *
 * - N key: toggle no jump delay.
 * - K key: open the editor to drag the keystrokes around (scroll = resize, R = reset, ESC = save).
 * - The SPACE box flashes once per real jump / tap instead of staying lit while held.
 */
@Mod(modid = "njdkeys", name = "NJD Keystrokes", version = "1.1", clientSideOnly = true)
public class NJDKeystrokes {

    private static final int KEYS_W = 64;
    private static final int KEYS_H = 58;
    private static final int MAX_FLASH_TICKS = 3; // longest the space box lights up per jump

    private final Minecraft mc = Minecraft.getMinecraft();
    private final KeyBinding toggleKey = new KeyBinding("Toggle NJD", Keyboard.KEY_N, "NJD Keystrokes");
    private final KeyBinding editKey = new KeyBinding("Move keystrokes", Keyboard.KEY_K, "NJD Keystrokes");

    private Field jumpTicksField;
    private boolean njdEnabled = true;
    private boolean warnedHook = false;

    // overlay position / size (saved to config/njdkeys.properties)
    private int keysX = 8;
    private int keysY = 100;
    private float keysScale = 1.0F;

    // space box state
    private boolean lastOnGround = true;
    private int tapFlash = 0;
    private int heldTicks = 0;
    private boolean spaceLit = false;
    private int sinceJump = 999;      // ticks since the last jump
    private int lastInterval = 0;     // ticks between the last two jumps
    private String spaceLabel = "SPACE";

    @EventHandler
    public void init(FMLInitializationEvent event) {
        try {
            // SRG name first (normal game), MCP name second (dev), obf name last
            jumpTicksField = ReflectionHelper.findField(EntityLivingBase.class, "field_70773_bE", "jumpTicks", "bn");
            jumpTicksField.setAccessible(true);
        } catch (Exception e) {
            System.err.println("[NJDKeystrokes] Could not find jumpTicks field: " + e);
            jumpTicksField = null;
        }
        loadConfig();
        ClientRegistry.registerKeyBinding(toggleKey);
        ClientRegistry.registerKeyBinding(editKey);
        MinecraftForge.EVENT_BUS.register(this);
        net.minecraftforge.fml.common.FMLCommonHandler.instance().bus().register(this);
    }

    // ---------- config ----------

    private File configFile() {
        return new File(mc.mcDataDir, "config/njdkeys.properties");
    }

    private void loadConfig() {
        try {
            File f = configFile();
            if (!f.exists()) return;
            Properties pr = new Properties();
            FileInputStream in = new FileInputStream(f);
            try {
                pr.load(in);
            } finally {
                in.close();
            }
            keysX = Integer.parseInt(pr.getProperty("x", "8"));
            keysY = Integer.parseInt(pr.getProperty("y", "100"));
            keysScale = Float.parseFloat(pr.getProperty("scale", "1.0"));
        } catch (Exception ignored) {
        }
    }

    private void saveConfig() {
        try {
            File f = configFile();
            f.getParentFile().mkdirs();
            Properties pr = new Properties();
            pr.setProperty("x", String.valueOf(keysX));
            pr.setProperty("y", String.valueOf(keysY));
            pr.setProperty("scale", String.valueOf(keysScale));
            FileOutputStream out = new FileOutputStream(f);
            try {
                pr.store(out, "NJD Keystrokes");
            } finally {
                out.close();
            }
        } catch (Exception ignored) {
        }
    }

    // ---------- events ----------

    @SubscribeEvent
    public void onKey(InputEvent.KeyInputEvent e) {
        if (toggleKey.isPressed()) {
            njdEnabled = !njdEnabled;
            if (mc.thePlayer != null) {
                mc.thePlayer.addChatMessage(new ChatComponentText(
                        "§7[NJD] " + (njdEnabled ? "§aON" : "§cOFF")));
            }
        }
        if (editKey.isPressed() && mc.currentScreen == null) {
            mc.displayGuiScreen(new EditorScreen(this));
        }
    }

    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent e) {
        EntityPlayer p = mc.thePlayer;
        if (p == null || mc.theWorld == null) return;

        if (e.phase == TickEvent.Phase.START) {
            if (jumpTicksField == null && !warnedHook) {
                warnedHook = true;
                p.addChatMessage(new ChatComponentText(
                        "§c[NJD] Could not hook jump delay, NJD will not work. Check the game log."));
            }
            // runs before the player's onLivingUpdate, so the jump check sees 0
            if (njdEnabled && jumpTicksField != null) {
                try {
                    jumpTicksField.setInt(p, 0);
                } catch (Exception ex) {
                    jumpTicksField = null;
                }
            }
            return;
        }

        // END phase
        boolean rawDown = mc.currentScreen == null && mc.gameSettings.keyBindJump.isKeyDown();
        heldTicks = rawDown ? heldTicks + 1 : 0;

        boolean onGround = p.onGround;
        sinceJump = Math.min(sinceJump + 1, 999);

        boolean jumped = false;
        if (jumpTicksField != null) {
            try {
                // the game sets jumpTicks to 10 in the exact tick a jump happens
                // (works for head hitters too, unlike checking upward speed)
                jumped = jumpTicksField.getInt(p) == 10;
            } catch (Exception ex) {
                jumpTicksField = null;
            }
        }
        if (jumpTicksField == null) {
            jumped = lastOnGround && !onGround && p.motionY > 0;
        }
        lastOnGround = onGround;

        if (jumped) {
            lastInterval = (sinceJump <= 99) ? sinceJump : 0;
            // fast jumps (head hitters) flash for 1 tick so every tap is visible
            tapFlash = (lastInterval > 0 && lastInterval <= 3) ? 1 : MAX_FLASH_TICKS;
            sinceJump = 0;
        } else if (tapFlash > 0) {
            tapFlash--;
        }

        // lit on each real jump, or on a short manual tap; NOT while the key is just held
        spaceLit = tapFlash > 0 || (rawDown && heldTicks <= 2);
        // show the ticks between the last two jumps (for timing slab / stair boosts)
        spaceLabel = (lastInterval > 0 && sinceJump < 60) ? "SPACE " + lastInterval + "t" : "SPACE";
    }

    @SubscribeEvent
    public void onRender(RenderGameOverlayEvent.Post e) {
        if (e.type != RenderGameOverlayEvent.ElementType.ALL) return;
        if (mc.thePlayer == null || mc.gameSettings.showDebugInfo) return;
        if (mc.currentScreen instanceof EditorScreen) return;
        drawKeys(keysX, keysY, keysScale, spaceLit, spaceLabel);
    }

    // ---------- drawing ----------

    private void drawKeys(int x, int y, float scale, boolean space, String spaceText) {
        GlStateManager.pushMatrix();
        GlStateManager.translate((float) x, (float) y, 0.0F);
        GlStateManager.scale(scale, scale, 1.0F);

        drawKey(22, 0, 20, 20, "W", mc.gameSettings.keyBindForward.isKeyDown());
        drawKey(0, 22, 20, 20, "A", mc.gameSettings.keyBindLeft.isKeyDown());
        drawKey(22, 22, 20, 20, "S", mc.gameSettings.keyBindBack.isKeyDown());
        drawKey(44, 22, 20, 20, "D", mc.gameSettings.keyBindRight.isKeyDown());
        drawKey(0, 44, KEYS_W, 14, spaceText, space);

        GlStateManager.popMatrix();
    }

    private void drawKey(int x, int y, int w, int h, String label, boolean down) {
        Gui.drawRect(x, y, x + w, y + h, down ? 0xB0FFFFFF : 0x80000000);
        int color = down ? 0x000000 : 0xFFFFFF;
        int tw = mc.fontRendererObj.getStringWidth(label);
        mc.fontRendererObj.drawString(label, x + (w - tw) / 2, y + (h - 8) / 2, color);
    }

    // ---------- editor screen ----------

    public static class EditorScreen extends GuiScreen {
        private final NJDKeystrokes mod;
        private boolean dragging = false;
        private int grabX, grabY;

        EditorScreen(NJDKeystrokes mod) {
            this.mod = mod;
        }

        private boolean inside(int mx, int my) {
            int w = (int) (KEYS_W * mod.keysScale);
            int h = (int) (KEYS_H * mod.keysScale);
            return mx >= mod.keysX && mx <= mod.keysX + w && my >= mod.keysY && my <= mod.keysY + h;
        }

        @Override
        public void drawScreen(int mouseX, int mouseY, float partialTicks) {
            drawDefaultBackground();
            mod.drawKeys(mod.keysX, mod.keysY, mod.keysScale, false, "SPACE");
            drawCenteredString(fontRendererObj,
                    "Drag to move  |  Scroll to resize  |  R to reset  |  ESC to save",
                    width / 2, 12, 0xFFFFFF);
            super.drawScreen(mouseX, mouseY, partialTicks);
        }

        @Override
        protected void mouseClicked(int mouseX, int mouseY, int mouseButton) throws IOException {
            if (mouseButton == 0 && inside(mouseX, mouseY)) {
                dragging = true;
                grabX = mouseX - mod.keysX;
                grabY = mouseY - mod.keysY;
            }
            super.mouseClicked(mouseX, mouseY, mouseButton);
        }

        @Override
        protected void mouseClickMove(int mouseX, int mouseY, int clickedMouseButton, long timeSinceLastClick) {
            if (dragging) {
                int w = (int) (KEYS_W * mod.keysScale);
                int h = (int) (KEYS_H * mod.keysScale);
                mod.keysX = Math.max(0, Math.min(width - w, mouseX - grabX));
                mod.keysY = Math.max(0, Math.min(height - h, mouseY - grabY));
            }
        }

        @Override
        protected void mouseReleased(int mouseX, int mouseY, int state) {
            dragging = false;
            super.mouseReleased(mouseX, mouseY, state);
        }

        @Override
        public void handleMouseInput() throws IOException {
            super.handleMouseInput();
            int wheel = Mouse.getEventDWheel();
            if (wheel != 0) {
                float s = mod.keysScale + (wheel > 0 ? 0.1F : -0.1F);
                mod.keysScale = Math.max(0.5F, Math.min(3.0F, s));
            }
        }

        @Override
        protected void keyTyped(char typedChar, int keyCode) throws IOException {
            if (keyCode == Keyboard.KEY_R) {
                mod.keysX = 8;
                mod.keysY = 100;
                mod.keysScale = 1.0F;
            } else {
                super.keyTyped(typedChar, keyCode);
            }
        }

        @Override
        public void onGuiClosed() {
            mod.saveConfig();
        }

        @Override
        public boolean doesGuiPauseGame() {
            return false;
        }
    }
}
