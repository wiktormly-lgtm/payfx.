package payfx;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import it.unimi.dsi.fastutil.ints.IntList;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.item.component.FireworkExplosion;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayDeque;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class PayFx implements ClientModInitializer {
	// CHANGE THESE if ShoreSMP words its payment message differently.
	private static final Pattern[] MESSAGES = {
		Pattern.compile("^\\W*(?<name>\\.?\\w{3,16}) (?:has )?(?:paid|sent) you \\$?(?<amt>[\\d,.]+ ?[kmbKMB]?)"),
		Pattern.compile("^\\W*You (?:have )?received \\$?(?<amt>[\\d,.]+ ?[kmbKMB]?) from (?<name>\\.?\\w{3,16})")
	};

	private record Pay(double value, String name, String amount) {}

	private static final int LENGTH = 120; // ticks (6 seconds)
	private static final int DRAGON_ID = -777001;
	private static final ArrayDeque<Pay> QUEUE = new ArrayDeque<>();
	private static Pay now;
	private static int age;
	private static EnderDragon dragon;
	private static Vec3 centre;

	@Override
	public void onInitializeClient() {
		ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
			if (!overlay) check(message.getString());
		});

		ClientTickEvents.END_CLIENT_TICK.register(PayFx::tick);
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath("payfx", "hud"), (g, delta) -> draw(g));

		// Test without real money: /testpay 5b
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, access) -> dispatcher.register(
			ClientCommandManager.literal("testpay").then(
				ClientCommandManager.argument("amount", StringArgumentType.word()).executes(ctx -> {
					check("Steve paid you $" + StringArgumentType.getString(ctx, "amount"));
					return 1;
				}))));
	}

	private static void check(String text) {
		for (Pattern p : MESSAGES) {
			Matcher m = p.matcher(text);
			if (!m.find()) continue;
			String amt = m.group("amt").replace(",", "").replace(" ", "").toLowerCase();
			double mult = 1;
			if (amt.endsWith("k")) mult = 1e3;
			else if (amt.endsWith("m")) mult = 1e6;
			else if (amt.endsWith("b")) mult = 1e9;
			if (mult > 1) amt = amt.substring(0, amt.length() - 1);
			try {
				play(Double.parseDouble(amt) * mult, m.group("name"), m.group("amt"));
			} catch (NumberFormatException ignored) {
			}
			return;
		}
	}

	private static void play(double value, String name, String shown) {
		if (value >= 10e6) QUEUE.add(new Pay(value, name, shown));
	}

	private static void tick(Minecraft mc) {
		if (mc.level == null || mc.player == null) {
			now = null;
			dragon = null;
			QUEUE.clear();
			return;
		}
		if (now == null) {
			now = QUEUE.poll();
			age = 0;
			if (now == null) return;
			start(mc);
		}
		age++;
		if (dragon != null) {
			double a = age * 0.05;
			dragon.setPos(centre.x + Math.cos(a) * 18, centre.y + 10, centre.z + Math.sin(a) * 18);
			dragon.setYRot((float) Math.toDegrees(a));
		}
		if (now.value() >= 5e9 && now.value() < 10e9 && age % 10 == 0) firework(mc);
		if (age >= LENGTH) {
			if (dragon != null) mc.level.removeEntity(DRAGON_ID, Entity.RemovalReason.DISCARDED);
			dragon = null;
			now = null;
		}
	}

	private static void start(Minecraft mc) {
		double v = now.value();
		SoundEvent sound = SoundEvents.PLAYER_LEVELUP;
		if (v >= 100e9) sound = SoundEvents.END_PORTAL_SPAWN;
		else if (v >= 50e9) sound = SoundEvents.FIREWORK_ROCKET_LAUNCH;
		else if (v >= 10e9) {
			sound = SoundEvents.ENDER_DRAGON_GROWL;
			// A fake dragon only you can see
			centre = mc.player.position();
			dragon = new EnderDragon(EntityType.ENDER_DRAGON, mc.level);
			dragon.setId(DRAGON_ID);
			dragon.setPos(centre.x + 18, centre.y + 10, centre.z);
			mc.level.addEntity(dragon);
		} else if (v >= 500e6 && v < 1e9) firework(mc);
		mc.player.playSound(sound, 1.0f, 1.0f);
	}

	private static void firework(Minecraft mc) {
		var r = mc.player.getRandom();
		Vec3 p = mc.player.position().add(mc.player.getLookAngle().scale(12));
		var boom = new FireworkExplosion(FireworkExplosion.Shape.LARGE_BALL,
			IntList.of(r.nextInt(0xFFFFFF), 0xFFD700), IntList.of(0xFFFFFF), true, true);
		mc.level.createFireworks(p.x + r.nextInt(9) - 4, p.y + 6 + r.nextInt(5), p.z + r.nextInt(9) - 4, 0, 0, 0, List.of(boom));
	}

	private static void draw(GuiGraphics g) {
		if (now == null) return;
		var font = Minecraft.getInstance().font;
		int w = g.guiWidth(), h = g.guiHeight(), cx = w / 2, cy = h / 2;
		double v = now.value();
		String text = now.name() + " paid you $" + now.amount();

		if (v < 100e6) { // 10m: card slides in at the side
			int bw = font.width(text) + 16;
			int x = w - bw * Math.min(age, 10) / 10;
			g.fill(x, cy - 12, x + bw, cy + 12, 0xCC000000);
			g.drawString(font, text, x + 8, cy - 4, 0xFF55FF55);
			return;
		}

		if (v >= 100e9) galaxy(g, cx, cy);
		else if (v >= 50e9) rocket(g, cx, h - age * (h + 80) / LENGTH);
		else if (v >= 1e9 && v < 5e9) slots(g, cx, cy);
		else if (v < 500e6) { // 100m: pop-up box
			g.fill(cx - 80, cy - 30, cx + 80, cy + 30, 0xEE222244);
			g.drawCenteredString(font, "BIG PAYMENT!", cx, cy - 14, 0xFF55FFFF);
			g.drawCenteredString(font, "$" + now.amount(), cx, cy + 6, 0xFFFFD700);
		}

		// Name and amount at the top
		int half = font.width(text) / 2 + 10;
		g.fill(cx - half, 8, cx + half, 28, 0xCC000000);
		g.drawCenteredString(font, text, cx, 14, 0xFFFFD700);
	}

	private static void galaxy(GuiGraphics g, int cx, int cy) {
		g.fill(0, 0, g.guiWidth(), g.guiHeight(), 0x66100030);
		int[] colours = {0xFFFFFFFF, 0xFFAA88FF, 0xFF66CCFF, 0xFFFF88DD};
		for (int i = 0; i < 400; i++) {
			double dist = 4 + (i % 100) * 1.4;
			double a = (i % 4) * Math.PI / 2 + dist * 0.045 + age * 0.03 + Math.sin(i * 7.3) * 0.25;
			int x = cx + (int) (Math.cos(a) * dist);
			int y = cy + (int) (Math.sin(a) * dist * 0.6);
			int size = i % 9 == 0 ? 3 : 1;
			g.fill(x, y, x + size, y + size, colours[i % 4]);
		}
	}

	private static void rocket(GuiGraphics g, int cx, int y) {
		for (int i = 0; i < 10; i++) g.fill(cx - 10 + i, y - 20 + i * 2 - 2, cx + 10 - i, y - i * 2, 0xFFDD3333); // nose
		g.fill(cx - 10, y, cx + 10, y + 40, 0xFFEEEEEE); // body
		g.fill(cx - 5, y + 8, cx + 5, y + 18, 0xFF44AAFF); // window
		g.fill(cx - 18, y + 28, cx - 10, y + 44, 0xFFDD3333);
		g.fill(cx + 10, y + 28, cx + 18, y + 44, 0xFFDD3333);
		int flame = 12 + (age % 4) * 4;
		g.fill(cx - 7, y + 40, cx + 7, y + 40 + flame, 0xFFFF8800);
		g.fill(cx - 3, y + 40, cx + 3, y + 36 + flame, 0xFFFFFF55);
	}

	private static void slots(GuiGraphics g, int cx, int cy) {
		var font = Minecraft.getInstance().font;
		g.fill(cx - 75, cy - 40, cx + 75, cy + 40, 0xFFAA1111);
		for (int i = 0; i < 3; i++) {
			int x = cx - 44 + i * 44;
			g.fill(x - 18, cy - 22, x + 18, cy + 22, 0xFFFFFFFF);
			boolean stopped = age > 30 + i * 20;
			String digit = stopped ? "7" : String.valueOf((age + i * 3) % 10);
			g.pose().pushMatrix();
			g.pose().translate(x, cy);
			g.pose().scale(4, 4);
			g.drawString(font, digit, -font.width(digit) / 2, -4, 0xFFCC0000, false);
			g.pose().popMatrix();
		}
		if (age > 70) g.drawCenteredString(font, "JACKPOT!", cx, cy + 28, 0xFFFFFF55);
	}
}
