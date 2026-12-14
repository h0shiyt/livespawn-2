package dev.livespawn;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Queue;

public final class LiveSpawn implements ModInitializer {
    public static final Logger LOG = LoggerFactory.getLogger("livespawn");
    private static final Rules RULES = new Rules();
    private static final Queue<String> PENDING = new ArrayDeque<>();
    private static final Queue<String[]> BANNERS = new ArrayDeque<>();
    private static int bannerWait;
    private static volatile MinecraftServer server;

    private final Socket tiktok = new Socket("TikFinity", "ws://127.0.0.1:21213/", null, Events::tiktok);
    private final Socket kick = new Socket("Streamer.bot", "ws://127.0.0.1:8080/",
            "{\"request\":\"Subscribe\",\"id\":\"livespawn\",\"events\":{\"Kick\":[\"Subscription\","
            + "\"Resubscription\",\"GiftSubscription\",\"MassGiftSubscription\",\"KicksGifted\",\"RewardRedemption\"]}}",
            Events::kick);

    @Override
    public void onInitialize() {
        reload();
        ServerLifecycleEvents.SERVER_STARTED.register(s -> {
            server = s;
            tiktok.start();
            kick.start();
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(s -> {
            server = null;
            tiktok.stop();
            kick.stop();
            PENDING.clear();
            BANNERS.clear();
            bannerWait = 0;
        });
        // Maximo 2 comandos por tick para no congelar el juego
        ServerTickEvents.END_SERVER_TICK.register(s -> {
            if (s.getPlayerList().getPlayers().isEmpty()) return;
            showBanner(s);
            for (int i = 0; i < 2 && !PENDING.isEmpty(); i++) {
                String player = s.getPlayerList().getPlayers().get(0).getScoreboardName();
                s.getCommands().performPrefixedCommand(s.createCommandSourceStack().withSuppressedOutput(),
                        "execute as " + player + " at @s run " + PENDING.poll());
            }
        });
        registerCommands();
    }

    private static void run(MinecraftServer s, String command) {
        s.getCommands().performPrefixedCommand(s.createCommandSourceStack().withSuppressedOutput(), command);
    }

    /** Un cartel cada 4 segundos para que no se pisen. */
    private static void showBanner(MinecraftServer s) {
        if (bannerWait > 0) { bannerWait--; return; }
        String[] b = BANNERS.poll();
        if (b == null) return;
        String title = "{text:\"" + b[0] + "\",color:\"" + b[1] + "\",bold:true}";
        String subtitle = "{text:\"" + b[2] + "\",color:\"white\"}";
        run(s, "title @a times 10 60 10");
        run(s, "title @a subtitle " + subtitle);
        run(s, "title @a title " + title);
        run(s, "tellraw @a {text:\"[" + b[3] + "] " + b[0] + " " + b[2] + "\",color:\"" + b[1] + "\"}");
        bannerWait = 80;
    }

    private static String clean(String text) {
        return text.replaceAll("[^\\p{L}\\p{N}_ .-]", "");
    }

    private static void banner(String type, long amount, String name, String user) {
        boolean tt = type.startsWith("tiktok");
        String platform = tt ? "TikTok" : "Kick";
        String what = switch (type) {
            case "tiktok monedas" -> "envió " + (name.isEmpty() ? "un regalo" : name) + " (" + amount + " monedas)";
            case "tiktok sub", "kick sub" -> "se suscribió";
            case "kick subregalada" -> "regaló " + amount + (amount == 1 ? " sub" : " subs");
            case "kick kicks" -> "envió " + amount + " KICKs";
            case "kick puntos" -> "canjeó " + (name.isEmpty() ? "una recompensa" : name);
            default -> "hizo algo";
        };
        if (BANNERS.size() < 50) {
            BANNERS.add(new String[] {user, tt ? "light_purple" : "green", what + " en " + platform, platform});
        }
    }

    /** Se puede llamar desde cualquier hilo. */
    static void fire(String type, long amount, String name, String user) {
        MinecraftServer s = server;
        if (s == null) return;
        // El nombre viene de un espectador: se limpia antes de meterlo en un comando
        String safe = clean(user);
        String who = safe.isEmpty() ? "Alguien" : safe;
        s.execute(() -> {
            banner(type, amount, clean(name), who);
            Rules.Rule rule = RULES.find(type, amount, name);
            if (rule == null) return;
            long times = 1;
            if (rule.repeat() != null) {
                times = rule.repeat().startsWith("{") ? amount : Long.parseLong(rule.repeat());
            }
            String command = rule.command()
                    .replace("{usuario}", safe.isEmpty() ? "alguien" : safe)
                    .replace("{cantidad}", Long.toString(amount));
            for (long i = 0; i < Math.min(times, 50) && PENDING.size() < 500; i++) PENDING.add(command);
        });
    }

    private static String reload() {
        try {
            List<Integer> bad = RULES.load();
            String result = bad.isEmpty() ? "Reglas cargadas" : "Lineas con error: " + bad;
            LOG.info(result);
            return result;
        } catch (IOException e) {
            LOG.error("No se pudo leer livespawn.txt", e);
            return "No se pudo leer livespawn.txt (guardalo en UTF-8)";
        }
    }

    private static int reply(CommandSourceStack source, String text) {
        source.sendSuccess(() -> Component.literal(text), false);
        return 1;
    }

    private static int test(CommandSourceStack source, String type, long amount, String name) {
        fire(type, amount, name, "Prueba");
        return reply(source, RULES.find(type, amount, name) == null ? "Ninguna regla encaja" : "Evento enviado");
    }

    private void registerCommands() {
        CommandRegistrationCallback.EVENT.register((dispatcher, access, environment) -> dispatcher.register(
            Commands.literal("livespawn")
                .requires(Commands.hasPermission(Commands.LEVEL_GAMEMASTERS))
                .then(Commands.literal("reload").executes(c -> reply(c.getSource(), reload())))
                .then(Commands.literal("estado").executes(c -> reply(c.getSource(),
                        "TikTok: " + (tiktok.connected() ? "conectado" : "desconectado")
                        + " | Kick: " + (kick.connected() ? "conectado" : "desconectado"))))
                .then(Commands.literal("test")
                    .then(Commands.literal("monedas").then(Commands.argument("n", IntegerArgumentType.integer(1))
                        .executes(c -> test(c.getSource(), "tiktok monedas", IntegerArgumentType.getInteger(c, "n"), ""))))
                    .then(Commands.literal("tiktoksub")
                        .executes(c -> test(c.getSource(), "tiktok sub", 1, "")))
                    .then(Commands.literal("sub")
                        .executes(c -> test(c.getSource(), "kick sub", 1, "")))
                    .then(Commands.literal("subregalada").then(Commands.argument("n", IntegerArgumentType.integer(1))
                        .executes(c -> test(c.getSource(), "kick subregalada", IntegerArgumentType.getInteger(c, "n"), ""))))
                    .then(Commands.literal("kicks").then(Commands.argument("n", IntegerArgumentType.integer(1))
                        .executes(c -> test(c.getSource(), "kick kicks", IntegerArgumentType.getInteger(c, "n"), ""))))
                    .then(Commands.literal("puntos").then(Commands.argument("nombre", StringArgumentType.greedyString())
                        .executes(c -> test(c.getSource(), "kick puntos", 1, StringArgumentType.getString(c, "nombre"))))))));
    }
}
