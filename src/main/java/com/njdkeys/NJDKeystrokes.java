package com.example.njdkeys;

import java.lang.reflect.Field;
import java.util.LinkedList;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.ScaledResolution;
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

/**
 * No Jump Delay + keystrokes overlay with jump timing (Forge 1.8.9).
 *
 * - Zeroes EntityLivingBase.jumpTicks every tick, so holding space jumps the
 *   instant you land (no 10-tick delay).
 * - Draws WASD + SPACE boxes, a scrolling per-tick timeline of your space
 *   presses (green = held) with a ground strip (blue = on ground), and
 *   ground/air tick counters so you can time slab / stair / 1+ block jumps.
 *
 * Toggle with the N key (rebindable in Controls).
 */
@Mod(modid = "njdkeys", name = "NJD Keystrokes", version = "1.0", clientSideOnly = true)
public class NJDKeystrokes {

    private static final int HISTORY = 40; // ticks shown in the timeline (2 seconds)

    private final Minecraft mc = Minecraft.getMinecraft();
    private final KeyBinding toggleKey = new KeyBinding("Toggle NJD", Keyboard.KEY_N, "NJD Keystrokes");

    private Field jumpTicksField;
    private boolean njdEnabled = true;

    // timeline data: one entry per client tick
    private final LinkedList<boolean[]> history = new LinkedList<boolean[]>(); // {spaceDown, onGround}

    private boolean lastOnGround = true;
    private int groundTicks = 0;
    private int airTicks = 0;
    private int lastGround = 0;
    private int lastAir = 0;

    @EventHandler
    public void init(FMLInitializationEvent event) {
        try {
            // SRG name first (normal game), MCP name second (dev environment)
            jumpTicksField = ReflectionHelper.findField(EntityLivingBase.class, "field_70773_bE", "jumpTicks");
            jumpTicksField.setAccessible(true);
        } catch (Exception e) {
            System.err.println("[NJDKeystrokes] Could not find jumpTicks field: " + e);
            jumpTicksField = null;
        }
        ClientRegistry.registerKeyBinding(toggleKey);
        MinecraftForge.EVENT_BUS.register(this);
        FMLCommonHandler_register();
    }

    // Forge 1.8.9 posts tick/input events on the FML bus, which is the same as the
    // Forge bus once registered through MinecraftForge.EVENT_BUS in 1.8.9.
    private void FMLCommonHandler_register() {
        net.minecraftforge.fml.common.FMLCommonHandler.instance().bus().register(this);
    }

    @SubscribeEvent
    public void onKey(InputEvent.KeyInputEvent e) {
        if (toggleKey.isPressed()) {
            njdEnabled = !njdEnabled;
            if (mc.thePlayer != null) {
                mc.thePlayer.addChatMessage(new ChatComponentText(
                        "\u00a77[NJD] " + (njdEnabled ? "\u00a7aON" : "\u00a7cOFF")));
            }
        }
    }

    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent e) {
        EntityPlayer p = mc.thePlayer;
        if (p == null || mc.theWorld == null) return;

        if (e.phase == TickEvent.Phase.START) {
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

        // END phase: record this tick
        boolean space = mc.currentScreen == null && mc.gameSettings.keyBindJump.isKeyDown();
        boolean onGround = p.onGround;

        history.addLast(new boolean[] { space, onGround });
        while (history.size() > HISTORY) history.removeFirst();

        if (onGround) {
            if (!lastOnGround) { // just landed
                lastAir = airTicks;
                airTicks = 0;
                groundTicks = 0;
            }
            groundTicks++;
        } else {
            if (lastOnGround) { // just left the ground
                lastGround = groundTicks;
                groundTicks = 0;
                airTicks = 0;
            }
            airTicks++;
        }
        lastOnGround = onGround;
    }

    @SubscribeEvent
    public void onRender(RenderGameOverlayEvent.Post e) {
        if (e.type != RenderGameOverlayEvent.ElementType.ALL) return;
        if (mc.thePlayer == null || mc.gameSettings.showDebugInfo) return;

        ScaledResolution sr = e.resolution;
        int x = 8;
        int y = sr.getScaledHeight() / 2 - 40;

        int box = 20;
        int gap = 2;

        // WASD
        drawKey(x + box + gap, y, box, box, "W", mc.gameSettings.keyBindForward.isKeyDown());
        drawKey(x, y + box + gap, box, box, "A", mc.gameSettings.keyBindLeft.isKeyDown());
        drawKey(x + box + gap, y + box + gap, box, box, "S", mc.gameSettings.keyBindBack.isKeyDown());
        drawKey(x + 2 * (box + gap), y + box + gap, box, box, "D", mc.gameSettings.keyBindRight.isKeyDown());

        // space bar
        int spaceY = y + 2 * (box + gap);
        int spaceW = 3 * box + 2 * gap;
        boolean space = mc.gameSettings.keyBindJump.isKeyDown();
        drawKey(x, spaceY, spaceW, 14, "SPACE", space);

        // timeline of space taps / ground contact
        int tlY = spaceY + 14 + gap + 2;
        int colW = Math.max(1, spaceW / HISTORY);
        int tlW = colW * HISTORY;
        Gui.drawRect(x, tlY, x + tlW, tlY + 14, 0x80000000);

        int i = 0;
        int offset = HISTORY - history.size(); // newest on the right
        for (boolean[] h : history) {
            int cx = x + (offset + i) * colW;
            if (h[0]) { // space held this tick
                Gui.drawRect(cx, tlY, cx + colW, tlY + 9, 0xFF55FF55);
            }
            // ground strip
            Gui.drawRect(cx, tlY + 10, cx + colW, tlY + 14, h[1] ? 0xFF5599FF : 0xFF333333);
            i++;
        }

        // timing readout
        int textY = tlY + 18;
        mc.fontRendererObj.drawStringWithShadow(
                "Ground: " + groundTicks + "t  (last " + lastGround + "t)", x, textY, 0xFFFFFF);
        mc.fontRendererObj.drawStringWithShadow(
                "Air: " + airTicks + "t  (last " + lastAir + "t)", x, textY + 10, 0xFFFFFF);
        mc.fontRendererObj.drawStringWithShadow(
                "NJD: " + (njdEnabled ? "\u00a7aON" : "\u00a7cOFF"), x, textY + 20, 0xFFFFFF);
    }

    private void drawKey(int x, int y, int w, int h, String label, boolean down) {
        Gui.drawRect(x, y, x + w, y + h, down ? 0xB0FFFFFF : 0x80000000);
        int color = down ? 0x000000 : 0xFFFFFF;
        int tw = mc.fontRendererObj.getStringWidth(label);
        mc.fontRendererObj.drawString(label, x + (w - tw) / 2, y + (h - 8) / 2, color);
    }
}
