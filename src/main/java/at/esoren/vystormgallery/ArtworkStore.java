package at.esoren.vystormgallery;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.Executor;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * The artworks of the server: {@code artworks.yml} (metadata, reports, painting bans) and one indexed PNG per artwork
 * in {@code artworks/}. Every file is written through Core's atomic file helper (temporary file, then a move), so a
 * crash never leaves half a file; writes run in order on one background writer (the plugin waits for it on disable).
 * An index that cannot be read is kept aside by Core and the store stays read-only until the next start, so nothing
 * overwrites it. A PNG that cannot be read is kept aside as well and the artwork starts blank.
 */
final class ArtworkStore {
    enum Result { SAVED, INVALID, LIMIT, TOTAL_LIMIT, BANNED, DUPLICATE, MISSING, UNAVAILABLE }
    record Outcome(Result result, Artwork artwork) {}
    record Ban(UUID player, String name, String reason, String by, long at) {}

    static final int DEFAULT_PER_PLAYER = 5, DEFAULT_TOTAL = 2000, CEILING = 100_000, NAME_LENGTH = 32, REASON_LENGTH = 100;

    private final Path index, folder;
    private final Logger log;
    private final AtomicFilesInterface files;
    private final Executor writer;
    private final Map<UUID, Artwork> artworks = new LinkedHashMap<>();
    private final Map<Integer, Artwork> byMap = new HashMap<>();
    private final Map<UUID, Ban> bans = new LinkedHashMap<>();
    private PaintPalette palette = PaintPalette.DEFAULT;
    private boolean readOnly;
    private int perPlayer = DEFAULT_PER_PLAYER, total = DEFAULT_TOTAL, previewMap = -1;

    /** @param writer runs the file writes in order (one background thread on the server, the caller's thread in tests) */
    ArtworkStore(Path dataFolder, Logger log, AtomicFilesInterface files, Executor writer) {
        this.index = dataFolder.resolve("artworks.yml");
        this.folder = dataFolder.resolve("artworks");
        this.log = log; this.files = files; this.writer = writer;
    }

    void palette(PaintPalette server) { if (server != null) palette = server; }
    PaintPalette palette() { return palette; }

    /** Reads the index; a broken file makes the store read-only (kept aside by Core, nothing is saved over it). */
    void load() {
        artworks.clear(); byMap.clear(); bans.clear(); readOnly = false; previewMap = -1;
        YamlConfiguration yaml = files.readYaml(index, log);
        if (yaml == null) { readOnly = true; return; }
        try {
            previewMap = yaml.getInt("preview-map", -1);
            ConfigurationSection section = yaml.getConfigurationSection("artworks");
            if (section != null) for (String key : section.getKeys(false)) {
                ConfigurationSection a = section.getConfigurationSection(key);
                if (a == null) throw new IllegalArgumentException("artwork " + key + " is not a section");
                UUID id = UUID.fromString(key), artist = UUID.fromString(a.getString("artist", ""));
                String name = a.getString("name", "");
                if (!ExhibitionStore.text(name, NAME_LENGTH, false)) throw new IllegalArgumentException("artwork " + key + " has an invalid name");
                Artwork artwork = new Artwork(id, artist, a.getString("artist-name", "?"), name, a.getLong("created", 0));
                artwork.changed = a.getLong("changed", artwork.created);
                artwork.mapId = a.getInt("map", -1);
                artwork.hidden = a.getBoolean("hidden", false);
                artwork.locked = a.getBoolean("locked", false);
                artwork.copyAllowed = a.getBoolean("copy", false);
                artwork.approved = a.getBoolean("approved", true);
                for (Map<?, ?> raw : a.getMapList("reports")) {
                    UUID by = UUID.fromString(String.valueOf(raw.get("by")));
                    Object at = raw.get("at");
                    artwork.reports.put(by, new Artwork.Report(by, String.valueOf(raw.get("name")), String.valueOf(raw.get("reason") == null ? "" : raw.get("reason")),
                            at instanceof Number n ? n.longValue() : 0));
                }
                artworks.put(id, artwork);
                if (artwork.mapId >= 0 && byMap.putIfAbsent(artwork.mapId, artwork) != null) throw new IllegalArgumentException("map " + artwork.mapId + " used twice");
            }
            ConfigurationSection banned = yaml.getConfigurationSection("bans");
            if (banned != null) for (String key : banned.getKeys(false)) {
                ConfigurationSection b = banned.getConfigurationSection(key);
                if (b == null) continue;
                UUID player = UUID.fromString(key);
                bans.put(player, new Ban(player, b.getString("name", "?"), b.getString("reason", ""), b.getString("by", "?"), b.getLong("at", 0)));
            }
        } catch (RuntimeException failure) {
            artworks.clear(); byMap.clear(); bans.clear(); readOnly = true;
            log.warning("artworks.yml was left unchanged and painting is read-only until the next start: " + failure.getMessage());
        }
    }

    boolean readOnly() { return readOnly; }

    void limits(int maxPerPlayer, int maxTotal) { perPlayer = Math.clamp(maxPerPlayer, 1, CEILING); total = Math.clamp(maxTotal, 1, CEILING); }
    int perPlayer() { return perPlayer; }
    int total() { return total; }

    Collection<Artwork> all() { return List.copyOf(artworks.values()); }
    Artwork get(UUID id) { return id == null ? null : artworks.get(id); }
    Artwork byMap(int mapId) { return byMap.get(mapId); }
    Set<Integer> mapIds() { return Set.copyOf(byMap.keySet()); }

    List<Artwork> byArtist(UUID artist) {
        List<Artwork> own = new ArrayList<>();
        for (Artwork a : artworks.values()) if (a.artist.equals(artist)) own.add(a);
        own.sort(Comparator.comparingLong((Artwork a) -> a.created));
        return own;
    }

    /** An artwork by its full id or the first characters of it (at least 4, unique). */
    Artwork find(String idOrPrefix) {
        if (idOrPrefix == null || idOrPrefix.length() < 4) return null;
        String wanted = idOrPrefix.toLowerCase(Locale.ROOT);
        Artwork found = null;
        for (Artwork a : artworks.values()) if (a.id.toString().startsWith(wanted)) { if (found != null) return null; found = a; }
        return found;
    }

    /** Moderation order: most reports first, then newest. */
    List<Artwork> review() {
        List<Artwork> list = new ArrayList<>(artworks.values());
        list.sort(Comparator.comparingInt((Artwork a) -> a.reports.size()).reversed().thenComparing(Comparator.comparingLong((Artwork a) -> a.changed).reversed()));
        return list;
    }

    // ---- changes ----

    Outcome create(UUID artist, String artistName, String name, boolean unlimited, long now) {
        if (readOnly) return new Outcome(Result.UNAVAILABLE, null);
        if (bans.containsKey(artist)) return new Outcome(Result.BANNED, null);
        String clean = name == null ? "" : name.strip();
        if (!ExhibitionStore.text(clean, NAME_LENGTH, false)) return new Outcome(Result.INVALID, null);
        if (!unlimited && byArtist(artist).size() >= perPlayer) return new Outcome(Result.LIMIT, null);
        if (artworks.size() >= total) return new Outcome(Result.TOTAL_LIMIT, null);
        Artwork artwork = new Artwork(UUID.randomUUID(), artist, artistName, clean, now);
        artwork.canvas(new PaintCanvas(PaintPalette.WHITE));
        artworks.put(artwork.id, artwork);
        saveIndex();
        return new Outcome(Result.SAVED, artwork);
    }

    /** Binds the artwork to its Bukkit map id (once, when its map is created). */
    Result bind(Artwork artwork, int mapId) {
        if (readOnly || artwork == null || artworks.get(artwork.id) != artwork) return Result.UNAVAILABLE;
        Artwork other = byMap.get(mapId);
        if (other != null && other != artwork) return Result.DUPLICATE;
        if (artwork.mapId >= 0) byMap.remove(artwork.mapId);
        artwork.mapId = mapId;
        byMap.put(mapId, artwork);
        saveIndex();
        return Result.SAVED;
    }

    Result rename(Artwork artwork, String name) {
        if (readOnly) return Result.UNAVAILABLE;
        if (artwork == null || artworks.get(artwork.id) != artwork) return Result.MISSING;
        String clean = name == null ? "" : name.strip();
        if (!ExhibitionStore.text(clean, NAME_LENGTH, false)) return Result.INVALID;
        artwork.name = clean;
        saveIndex();
        return Result.SAVED;
    }

    /** Saves after the caller changed flags (hidden, locked, copy, approved). */
    Result flags(Artwork artwork) {
        if (readOnly) return Result.UNAVAILABLE;
        if (artwork == null || artworks.get(artwork.id) != artwork) return Result.MISSING;
        saveIndex();
        return Result.SAVED;
    }

    Result report(Artwork artwork, UUID reporter, String reporterName, String reason, long now) {
        if (readOnly) return Result.UNAVAILABLE;
        if (artwork == null || artworks.get(artwork.id) != artwork) return Result.MISSING;
        String text = reason == null ? "" : reason.strip();
        if (!ExhibitionStore.text(text, REASON_LENGTH, true)) return Result.INVALID;
        if (artwork.reports.containsKey(reporter) || artwork.artist.equals(reporter)) return Result.DUPLICATE;
        artwork.reports.put(reporter, new Artwork.Report(reporter, reporterName, text, now));
        saveIndex();
        return Result.SAVED;
    }

    Result clearReports(Artwork artwork) {
        if (readOnly) return Result.UNAVAILABLE;
        if (artwork == null || artworks.get(artwork.id) != artwork) return Result.MISSING;
        artwork.reports.clear();
        saveIndex();
        return Result.SAVED;
    }

    /**
     * Removes the artwork from the index; its PNG is moved to {@code artworks/deleted/} (an admin can bring it back or
     * remove it). Copies hanging in frames show an empty canvas.
     */
    Result delete(Artwork artwork) {
        if (readOnly) return Result.UNAVAILABLE;
        if (artwork == null || artworks.remove(artwork.id) == null) return Result.MISSING;
        if (artwork.mapId >= 0) byMap.remove(artwork.mapId, artwork);
        Path png = pixelFile(artwork);
        Path target = folder.resolve("deleted").resolve(artwork.id + ".png");
        saveIndex(); // the index first: a crash in between leaves an orphan picture, never an entry without one
        writer.execute(() -> {
            try {
                if (Files.isRegularFile(png)) { Files.createDirectories(target.getParent()); Files.move(png, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING); }
            } catch (IOException failure) { log.warning("Deleted artwork " + artwork.id + ": its picture could not be moved to artworks/deleted: " + failure.getMessage()); }
        });
        return Result.SAVED;
    }

    Ban ban(UUID player) { return bans.get(player); }
    Collection<Ban> bans() { return List.copyOf(bans.values()); }

    Result ban(UUID player, String name, String reason, String by, long now) {
        if (readOnly) return Result.UNAVAILABLE;
        String text = reason == null ? "" : reason.strip();
        if (!ExhibitionStore.text(text, REASON_LENGTH, true)) return Result.INVALID;
        bans.put(player, new Ban(player, name, text, by, now));
        saveIndex();
        return Result.SAVED;
    }

    Result unban(UUID player) {
        if (readOnly) return Result.UNAVAILABLE;
        if (bans.remove(player) == null) return Result.MISSING;
        saveIndex();
        return Result.SAVED;
    }

    int previewMap() { return previewMap; }
    void previewMap(int mapId) { previewMap = mapId; saveIndex(); }

    // ---- pixels ----

    Path pixelFile(Artwork artwork) { return folder.resolve(artwork.id + ".png"); }

    /** Loads the pixels once (a blank canvas when there is no file; a broken file is kept aside). Server thread. */
    PaintCanvas pixels(Artwork artwork) {
        if (artwork.loaded()) return artwork.canvas();
        Path file = pixelFile(artwork);
        PaintCanvas canvas = new PaintCanvas(PaintPalette.WHITE);
        if (Files.isRegularFile(file)) {
            byte[] bytes;
            try { bytes = Files.readAllBytes(file); }
            catch (IOException unreadable) {
                artwork.keepFile = true; // a disk problem, not a broken picture: never save over it this run
                log.warning("Artwork " + artwork.id + " (" + artwork.name + "): its picture could not be read (" + unreadable.getMessage() + "); it is shown blank and not saved until the next start.");
                artwork.canvas(canvas);
                return canvas;
            }
            try {
                canvas = new PaintCanvas(ArtworkPng.read(bytes, palette), PaintPalette.WHITE);
            } catch (IOException | RuntimeException failure) {
                Path aside = files.moveAside(file);
                if (aside.equals(file)) artwork.keepFile = true;
                log.warning("Artwork " + artwork.id + " (" + artwork.name + "): its picture could not be read (" + failure.getMessage()
                        + ") and was kept as " + aside.getFileName() + "; the artwork starts blank.");
            }
        }
        artwork.canvas(canvas);
        return canvas;
    }

    /** Writes unsaved pixels: encoded now (server thread), written by the background writer. */
    void savePixels(Artwork artwork) { if (writePixels(artwork)) saveIndex(); }

    private boolean writePixels(Artwork artwork) {
        if (readOnly || artwork.keepFile || !artwork.loaded() || !artwork.unsaved || artworks.get(artwork.id) != artwork) return false;
        byte[] png;
        try { png = ArtworkPng.write(artwork.canvas().copy(), palette); }
        catch (IOException failure) { log.log(Level.WARNING, "Artwork " + artwork.id + " not saved", failure); return false; }
        artwork.unsaved = false;
        Path file = pixelFile(artwork);
        writer.execute(() -> {
            try { Files.createDirectories(folder); files.write(file, png); }
            catch (IOException failure) { log.warning("Artwork " + artwork.id + " (" + artwork.name + ") not saved: " + failure.getMessage()); }
        });
        return true;
    }

    /** Saves every artwork with unsaved pixels. */
    void saveAll() {
        boolean any = false;
        for (Artwork artwork : List.copyOf(artworks.values())) if (artwork.unsaved) { any = true; writePixels(artwork); }
        if (any) saveIndex();
    }

    // ---- index ----

    private void saveIndex() {
        if (readOnly) return;
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of("Vystorm Gallery artworks: painted pictures (pixels in artworks/<id>.png). Edit only while the server is stopped."));
        y.set("version", 1);
        if (previewMap >= 0) y.set("preview-map", previewMap);
        y.createSection("artworks");
        for (Artwork a : artworks.values()) {
            String p = "artworks." + a.id + ".";
            y.set(p + "artist", a.artist.toString());
            y.set(p + "artist-name", a.artistName);
            y.set(p + "name", a.name);
            y.set(p + "created", a.created);
            y.set(p + "changed", a.changed);
            y.set(p + "size", a.size());
            y.set(p + "map", a.mapId);
            y.set(p + "hidden", a.hidden);
            y.set(p + "locked", a.locked);
            y.set(p + "copy", a.copyAllowed);
            y.set(p + "approved", a.approved);
            List<Map<String, Object>> reports = new ArrayList<>();
            for (Artwork.Report r : a.reports.values()) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("by", r.reporter().toString()); row.put("name", r.reporterName()); row.put("reason", r.reason()); row.put("at", r.at());
                reports.add(row);
            }
            y.set(p + "reports", reports);
        }
        y.createSection("bans");
        for (Ban b : bans.values()) {
            String p = "bans." + b.player() + ".";
            y.set(p + "name", b.name()); y.set(p + "reason", b.reason()); y.set(p + "by", b.by()); y.set(p + "at", b.at());
        }
        byte[] bytes = y.saveToString().getBytes(StandardCharsets.UTF_8);
        writer.execute(() -> {
            try { Files.createDirectories(index.getParent()); files.write(index, bytes); }
            catch (IOException failure) { log.warning("artworks.yml not saved: " + failure.getMessage()); }
        });
    }
}
