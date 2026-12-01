package silicium.metal;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermissions;

public final class GameMode {
	private static final boolean ENABLED = Boolean.parseBoolean(System.getProperty("silicium.gamemode", "true"));
	private static final Path TOOL = ENABLED ? extract() : null;
	private static boolean forced;
	private static volatile boolean focus;

	private GameMode() {
	}

	public static void init() {
		if (!ENABLED) return;
		System.out.println("silicium-gamemode: init");
		Thread init = new Thread(() -> {
			synchronized (GameMode.class) {
				run(false);
				run(true);
				forced = true;
				focus = true;
			}
		}, "silicium-gamemode init");
		init.setDaemon(true);
		init.start();
		Runtime.getRuntime().addShutdownHook(new Thread(() -> {
			synchronized (GameMode.class) {
				if (forced) run(false);
			}
		}, "silicium-gamemode exit"));
	}

	public static synchronized void update(boolean focused) {
		focus = focused;
		if (!ENABLED || focused == forced) return;
		System.out.println("silicium-gamemode: focus=" + focused);
		run(focused);
		forced = focused;
	}

	private static void run(boolean on) {
		try {
			Process p = new ProcessBuilder(TOOL.toString(), "game-mode", "set", on ? "on" : "auto")
				.redirectErrorStream(true).start();
			String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
			int rc = p.waitFor();
			System.out.println("silicium-gamemode: " + out + " (" + rc + ")");
		} catch (IOException e) {
			System.err.println("silicium-gamemode: " + e);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	private static Path extract() {
		try (InputStream in = GameMode.class.getResourceAsStream("/silicium/gamemode/gamepolicyctl")) {
			if (in == null) throw new IllegalStateException("bundled gamepolicyctl is missing");
			Path dir = Files.createTempDirectory("silicium-gamemode");
			dir.toFile().deleteOnExit();
			Path tool = dir.resolve("gamepolicyctl");
			Files.copy(in, tool, StandardCopyOption.REPLACE_EXISTING);
			Files.setPosixFilePermissions(tool, PosixFilePermissions.fromString("rwx------"));
			tool.toFile().deleteOnExit();
			return tool;
		} catch (IOException e) {
			throw new IllegalStateException("can't extract gamepolicyctl", e);
		}
	}
}
