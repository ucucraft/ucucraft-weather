package net.ucucraft.weather.fx;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import java.util.logging.Logger;
import net.kyori.adventure.resource.ResourcePackInfo;
import net.kyori.adventure.resource.ResourcePackRequest;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.Bukkit;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;

/**
 * Serves the weather resource pack from a small built-in web server, offers it on join next to
 * any other pack ({@code replace(false)}), and tracks who has it loaded: display-entity effects
 * with pack models are only shown to those players, the rest get particles and vanilla sounds.
 */
public final class PackHost implements Listener {
    public static final UUID PACK_ID = UUID.nameUUIDFromBytes("ucucraft-weather:resource-pack".getBytes(StandardCharsets.UTF_8));

    private final Logger log;
    private final Set<UUID> loaded = ConcurrentHashMap.newKeySet();
    private HttpServer server;
    private ExecutorService executor;
    private String boundTo = "";
    private volatile byte[] bytes;
    private volatile String sha1;
    private boolean enabled, sendOnJoin, required, assumeLoaded, host, seasonColours;
    private int port;
    private double seasonFadeDays = 2;
    private String publicAddress = "", url = "";
    private Component prompt = Component.empty();

    public PackHost(Logger log) {
        this.log = log;
    }

    public void configure(ConfigurationSection s) {
        enabled = s == null || s.getBoolean("enabled", true);
        sendOnJoin = s == null || s.getBoolean("send-on-join", true);
        required = s != null && s.getBoolean("required", false);
        assumeLoaded = s != null && s.getBoolean("assume-loaded", false);
        url = s == null ? "" : Objects.requireNonNullElse(s.getString("url"), "").trim();
        seasonColours = s == null || s.getBoolean("season-colors", true);
        seasonFadeDays = s == null ? 2 : Math.max(0, s.getDouble("season-fade-days", 2));
        host = enabled && url.isEmpty() && (s == null || s.getBoolean("host.enabled", true));
        port = s == null ? 8102 : s.getInt("host.port", 8102);
        String bind = s == null ? "0.0.0.0" : s.getString("host.bind", "0.0.0.0");
        publicAddress = s == null ? "" : Objects.requireNonNullElse(s.getString("host.public-address"), "").trim();
        String p = s == null ? "" : Objects.requireNonNullElse(s.getString("prompt"), "");
        prompt = p.isBlank() ? Component.empty() : MiniMessage.miniMessage().deserialize(p);
        String target = host ? bind + ":" + port : "";
        if (target.equals(boundTo)) return;
        stopServer();
        if (!host) return;
        try {
            server = HttpServer.create(new InetSocketAddress(bind, port), 16);
            executor = Executors.newFixedThreadPool(2, r -> {
                Thread t = new Thread(r, "UcucraftWeather-PackHost");
                t.setDaemon(true);
                return t;
            });
            server.setExecutor(executor);
            server.createContext("/", this::handle);
            server.start();
            boundTo = target;
            log.info("Serving the weather resource pack on " + target);
        } catch (IOException | IllegalArgumentException e) {
            log.log(Level.WARNING, "Could not serve the weather resource pack on " + target
                + ". Eclipse corona, aurora curtains, waves and custom sounds need it.", e);
            stopServer();
        }
    }

    private int auroraPanels = PackBuilder.AURORA_PANELS;

    /** Panel count matches the panorama in the pack until it is rebuilt. */
    public int auroraPanels() { return auroraPanels; }

    /** Builds the pack, writes a copy for merging into other packs, and re-sends it if it changed. */
    public void build(Path copy, int curtains) {
        try {
            byte[] data = PackBuilder.zip(curtains);
            Files.createDirectories(copy.getParent());
            Files.write(copy, data);
            String hash = sha1(data);
            boolean changed = !hash.equals(sha1);
            auroraPanels = curtains;
            bytes = data;
            sha1 = hash;
            if (changed) for (Player p : Bukkit.getOnlinePlayers()) send(p);
        } catch (IOException | RuntimeException e) {
            log.log(Level.WARNING, "Could not build the weather resource pack", e);
        }
    }

    /** Whether the pack's shaders repaint grass and leaves for the season. */
    public boolean seasonColours() {
        return seasonColours;
    }

    /** Days at the end of a season over which the colours fade into the next one. */
    public double seasonFadeDays() {
        return seasonFadeDays;
    }

    /** Whether a player has the pack applied (or an admin says every client has it). */
    public boolean has(Player p) {
        return assumeLoaded || loaded.contains(p.getUniqueId());
    }

    public void stop() {
        stopServer();
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        loaded.remove(event.getPlayer().getUniqueId());
        if (sendOnJoin) send(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        loaded.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onStatus(PlayerResourcePackStatusEvent event) {
        if (!PACK_ID.equals(event.getID())) return;
        UUID id = event.getPlayer().getUniqueId();
        switch (event.getStatus()) {
            case SUCCESSFULLY_LOADED -> loaded.add(id);
            case DECLINED, FAILED_DOWNLOAD, INVALID_URL, FAILED_RELOAD, DISCARDED -> loaded.remove(id);
            default -> {}
        }
    }

    public boolean send(Player player) {
        if (!enabled || sha1 == null) return false;
        URI uri;
        if (!url.isEmpty()) uri = URI.create(url);
        else {
            if (server == null) return false;
            String hostName = publicAddress.isEmpty() ? connectHost(player) : publicAddress;
            if (hostName == null) {
                log.warning("Cannot tell which address " + player.getName() + " used to connect; set resource-pack.host.public-address.");
                return false;
            }
            uri = URI.create("http://" + hostName + ":" + port + "/" + sha1 + ".zip");
        }
        player.sendResourcePacks(ResourcePackRequest.resourcePackRequest()
            .packs(ResourcePackInfo.resourcePackInfo(PACK_ID, uri, sha1))
            .required(required).prompt(prompt).replace(false).build());
        return true;
    }

    private static String connectHost(Player player) {
        InetSocketAddress virtualHost = player.getVirtualHost();
        if (virtualHost == null) return null;
        String h = virtualHost.getHostString();
        int nul = h.indexOf('\0');
        if (nul >= 0) h = h.substring(0, nul);
        // Minecraft 26.4 adds "?_o=..." to an address it looked up itself.
        int query = h.indexOf('?');
        if (query >= 0) h = h.substring(0, query);
        while (h.endsWith(".")) h = h.substring(0, h.length() - 1);
        if (h.isEmpty() || !h.matches("[A-Za-z0-9.:\\-\\[\\]]+")) return null;
        return h.contains(":") && !h.startsWith("[") ? "[" + h + "]" : h;
    }

    private void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            byte[] data = bytes;
            String method = exchange.getRequestMethod();
            if (data == null || !(method.equals("GET") || method.equals("HEAD")) || !exchange.getRequestURI().getPath().endsWith(".zip")) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            exchange.getResponseHeaders().set("Content-Type", "application/zip");
            exchange.getResponseHeaders().set("Cache-Control", "public, max-age=31536000, immutable");
            if (method.equals("HEAD")) {
                exchange.sendResponseHeaders(200, -1);
                return;
            }
            exchange.sendResponseHeaders(200, data.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(data);
            }
        }
    }

    private void stopServer() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
        boundTo = "";
    }

    static String sha1(byte[] data) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(data));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
