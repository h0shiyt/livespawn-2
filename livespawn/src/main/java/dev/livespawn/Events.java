package dev.livespawn;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Traduce los mensajes de TikFinity y Streamer.bot. */
public final class Events {
    private static volatile long lastMassGift;

    static void tiktok(String text) {
        JsonObject msg = JsonParser.parseString(text).getAsJsonObject();
        if (!msg.has("event") || !msg.has("data") || !msg.get("data").isJsonObject()) return;
        String event = msg.get("event").getAsString();
        JsonObject d = msg.getAsJsonObject("data");
        String user = string(d, "nickname", "uniqueId");

        if (event.equals("gift")) {
            // Los regalos en combo llegan varias veces: solo cuenta el final
            boolean combo = number(d, 0, "giftType") == 1;
            if (combo && d.has("repeatEnd") && !truthy(d.get("repeatEnd"))) return;
            long coins = number(d, 0, "diamondCount") * number(d, 1, "repeatCount");
            LiveSpawn.fire("tiktok monedas", coins, string(d, "giftName"), user);
        } else if (event.equals("subscribe")) {
            LiveSpawn.fire("tiktok sub", 1, "", user);
        }
    }

    static void kick(String text) {
        JsonObject msg = JsonParser.parseString(text).getAsJsonObject();
        if (!msg.has("event") || !msg.get("event").isJsonObject()) return;
        JsonObject event = msg.getAsJsonObject("event");
        if (!"Kick".equals(string(event, "source"))) return;
        String type = string(event, "type");
        JsonObject d = msg.has("data") && msg.get("data").isJsonObject() ? msg.getAsJsonObject("data") : new JsonObject();

        // Queda en el log para ajustar los campos si algo no cuadra
        LiveSpawn.LOG.info("Kick {}: {}", type, d);

        String user = string(child(d, "user", "gifter", "sender"), "name", "username", "login");
        if (user.isEmpty()) user = string(d, "userName", "username", "user_name");

        switch (type) {
            case "Subscription", "Resubscription" -> LiveSpawn.fire("kick sub", 1, "", user);
            case "MassGiftSubscription" -> {
                lastMassGift = System.currentTimeMillis();
                long count = number(d, 0, "count", "total", "giftCount", "quantity");
                if (count == 0 && d.has("recipients") && d.get("recipients").isJsonArray()) {
                    count = d.getAsJsonArray("recipients").size();
                }
                LiveSpawn.fire("kick subregalada", Math.max(1, count), "", user);
            }
            case "GiftSubscription" -> {
                // Espera por si forma parte de un regalo masivo, para no contar doble
                String gifter = user;
                long arrived = System.currentTimeMillis();
                CompletableFuture.delayedExecutor(3, TimeUnit.SECONDS).execute(() -> {
                    if (Math.abs(arrived - lastMassGift) > 3000) LiveSpawn.fire("kick subregalada", 1, "", gifter);
                });
            }
            case "KicksGifted" -> {
                long amount = number(d, 0, "amount", "kicks", "quantity");
                if (amount == 0) amount = number(child(d, "gift"), 0, "amount", "kicks", "cost");
                LiveSpawn.fire("kick kicks", amount, "", user);
            }
            case "RewardRedemption" -> {
                String reward = string(child(d, "reward"), "title", "name");
                if (reward.isEmpty()) reward = string(d, "rewardName", "rewardTitle", "title");
                LiveSpawn.fire("kick puntos", 1, reward, user);
            }
            default -> { }
        }
    }

    private static JsonObject child(JsonObject o, String... keys) {
        for (String k : keys) if (o.has(k) && o.get(k).isJsonObject()) return o.getAsJsonObject(k);
        return new JsonObject();
    }

    private static String string(JsonObject o, String... keys) {
        for (String k : keys) if (o.has(k) && o.get(k).isJsonPrimitive()) return o.get(k).getAsString();
        return "";
    }

    private static long number(JsonObject o, long fallback, String... keys) {
        for (String k : keys) {
            if (o.has(k) && o.get(k).isJsonPrimitive()) {
                try { return o.get(k).getAsLong(); } catch (NumberFormatException ignored) { }
            }
        }
        return fallback;
    }

    private static boolean truthy(JsonElement e) {
        String s = e.getAsString();
        return s.equals("true") || s.equals("1");
    }
}
