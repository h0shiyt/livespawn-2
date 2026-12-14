package dev.livespawn;

import net.fabricmc.loader.api.FabricLoader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Lee config/livespawn.txt */
public final class Rules {
    public record Rule(String type, long min, long max, String name, String repeat, String command) {}

    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("livespawn.txt");
    private static final Pattern LINE = Pattern.compile(
            "^(tiktok monedas|tiktok sub|kick sub|kick subregalada|kick kicks|kick puntos)"
            + "(?:\\s+(\\d+)(?:(\\.\\.)(\\d+)|(\\+))?|\\s+\"([^\"]+)\")?"
            + "\\s*->\\s*(?:x(\\d+|\\{cantidad\\})\\s+)?/?(.+)$", Pattern.CASE_INSENSITIVE);

    private static final String DEFAULTS = """
            # Formato:  EVENTO  ->  [xVECES]  comando de Minecraft
            # Las lineas con # se ignoran. Despues de editar: /livespawn reload
            # Variables: {usuario} {cantidad}

            tiktok monedas 1..99     -> give @s minecraft:bread 3
            tiktok monedas 100..999  -> x3 summon minecraft:zombie ~ ~ ~3
            tiktok monedas 1000+     -> summon minecraft:warden ~ ~ ~5
            tiktok sub               -> give @s minecraft:golden_apple 2

            kick sub                 -> give @s minecraft:diamond 5
            kick subregalada         -> x{cantidad} summon minecraft:creeper ~ ~ ~4
            kick kicks 500+          -> summon minecraft:lightning_bolt ~ ~ ~3
            kick puntos "Araña"      -> summon minecraft:spider ~ ~ ~3
            """;

    private volatile List<Rule> rules = List.of();

    /** Devuelve los numeros de linea que no se entendieron. */
    public List<Integer> load() throws IOException {
        if (Files.notExists(FILE)) Files.writeString(FILE, DEFAULTS, StandardCharsets.UTF_8);
        List<Rule> loaded = new ArrayList<>();
        List<Integer> bad = new ArrayList<>();
        List<String> lines = Files.readAllLines(FILE, StandardCharsets.UTF_8);
        for (int i = 0; i < lines.size(); i++) {
            String line = lines.get(i).replace("\uFEFF", "").trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            Matcher m = LINE.matcher(line);
            if (!m.matches()) { bad.add(i + 1); continue; }
            try {
                long min = m.group(2) == null ? 0 : Long.parseLong(m.group(2));
                long max = m.group(4) != null ? Long.parseLong(m.group(4))
                        : (m.group(2) == null || m.group(5) != null) ? Long.MAX_VALUE : min;
                loaded.add(new Rule(m.group(1).toLowerCase(), min, max, m.group(6), m.group(7), m.group(8)));
            } catch (NumberFormatException e) {
                bad.add(i + 1);
            }
        }
        rules = List.copyOf(loaded);
        return bad;
    }

    /** Primera regla que encaja: cada evento dispara una sola. */
    public Rule find(String type, long amount, String name) {
        for (Rule r : rules) {
            if (!r.type().equals(type)) continue;
            if (r.name() != null && !r.name().equalsIgnoreCase(name)) continue;
            if (amount >= r.min() && amount <= r.max()) return r;
        }
        return null;
    }
}
