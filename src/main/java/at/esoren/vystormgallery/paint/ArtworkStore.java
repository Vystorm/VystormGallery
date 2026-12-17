package at.esoren.vystormgallery.paint;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import at.esoren.vystormgallery.ExhibitionStore;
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
 * Invalid indexes stay read-only until repaired and reloaded. Unreadable pictures remain in place and cannot be edited.
 * <p>
 * Its shared state is guarded by synchronized methods; files are written on the background writer. Internal, not API:
 * public only for the tests of the gallery root package.
 */
public final class ArtworkStore {
    enum Result { SAVED, INVALID, LIMIT, TOTAL_LIMIT, BANNED, DUPLICATE, MISSING, UNAVAILABLE, PENDING, REVIEW_HOLD }
    record Outcome(Result result, Artwork artwork) {}
    public record Ban(UUID player, String name, String reason, String by, long at) {}

    static final int DEFAULT_PER_PLAYER = 5, DEFAULT_TOTAL = 2000, CEILING = 100_000, NAME_LENGTH = 32, REASON_LENGTH = 100;

    private final Path index, folder;
    private final Logger log;
    private final AtomicFilesInterface files;
    private final Executor writer;
    private final Map<UUID, Artwork> artworks = new LinkedHashMap<>();
    private final Map<Integer, Artwork> byMap = new HashMap<>();
    private final Map<UUID, Ban> bans = new LinkedHashMap<>();
    private PaintPalette palette = PaintPalette.DEFAULT;
    private boolean readOnly, indexPending;
    final Set<String> pendingActions = new LinkedHashSet<>();
    private final java.util.concurrent.ConcurrentLinkedQueue<UUID> savedPixels = new java.util.concurrent.ConcurrentLinkedQueue<>();
    UUID nextSaved() { return savedPixels.poll(); }
    synchronized boolean indexPending() { return indexPending; }
    private int perPlayer = DEFAULT_PER_PLAYER, total = DEFAULT_TOTAL, previewMap = -1;

    /** @param writer runs the file writes in order (one background thread on the server, the caller's thread in tests) */
    ArtworkStore(Path dataFolder, Logger log, AtomicFilesInterface files, Executor writer) {
        this.index = dataFolder.resolve("artworks.yml");
        this.folder = dataFolder.resolve("artworks");
        this.log = log; this.files = files; this.writer = writer;
    }

    synchronized void palette(PaintPalette server) { if (server != null) palette = server; }
    synchronized PaintPalette palette() { return palette; }

    /** Reads the index; a broken file makes the store read-only (kept aside by Core, nothing is saved over it). */
    synchronized void load() {
        artworks.clear(); byMap.clear(); bans.clear(); readOnly = false; previewMap = -1;
        YamlConfiguration yaml = files.readYaml(index, log);
        if (yaml == null) { readOnly = true; return; }
        try {
            previewMap = yaml.getInt("preview-map", -1);
            ConfigurationSection section = yaml.getConfigurationSection("artworks");
            if (section != null) for (String key : section.getKeys(false)) try {
                ConfigurationSection a = section.getConfigurationSection(key);
                if (a == null) throw new IllegalArgumentException("artwork " + key + " is not a section");
                Artwork artwork = decode(key, a);
                UUID id = artwork.id;
                if (artwork.mapId >= 0 && byMap.putIfAbsent(artwork.mapId, artwork) != null) throw new IllegalArgumentException("map " + artwork.mapId + " used twice");
                artworks.put(id, artwork);
            } catch (RuntimeException invalid) {
                readOnly = true;
                log.warning("Invalid artwork " + key + ": " + invalid.getMessage());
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
            log.warning("artworks.yml was left unchanged and painting is read-only until repaired and reloaded: " + failure.getMessage());
        }
    }

    synchronized void reloadRepaired() { if (readOnly && Files.isRegularFile(index)) load(); }

    private static Artwork decode(String key, ConfigurationSection a) {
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
        artwork.publishedSnapshot = a.getBoolean("published-snapshot", false);
        artwork.submitted = a.getBoolean("submitted", true);
        for (Map<?, ?> raw : a.getMapList("reports")) {
            UUID by = UUID.fromString(String.valueOf(raw.get("by")));
            Object at = raw.get("at");
            artwork.reports.put(by, new Artwork.Report(by, String.valueOf(raw.get("name")), String.valueOf(raw.get("reason") == null ? "" : raw.get("reason")),
                    at instanceof Number n ? n.longValue() : 0, Boolean.TRUE.equals(raw.get("snapshot"))));
        }
        return artwork;
    }

    synchronized boolean readOnly() { return readOnly; }

    synchronized void limits(int maxPerPlayer, int maxTotal) { perPlayer = Math.clamp(maxPerPlayer, 1, CEILING); total = Math.clamp(maxTotal, 1, CEILING); }
    synchronized int perPlayer() { return perPlayer; }
    synchronized int total() { return total; }

    public synchronized Collection<Artwork> all() { return List.copyOf(artworks.values()); }
    synchronized Artwork get(UUID id) { return id == null ? null : artworks.get(id); }
    synchronized Artwork byMap(int mapId) { return byMap.get(mapId); }
    synchronized Set<Integer> mapIds() { return Set.copyOf(byMap.keySet()); }

    synchronized List<Artwork> byArtist(UUID artist) {
        List<Artwork> own = new ArrayList<>();
        for (Artwork a : artworks.values()) if (a.artist.equals(artist)) own.add(a);
        own.sort(Comparator.comparingLong((Artwork a) -> a.created));
        return own;
    }

    /** An artwork by its full id or the first characters of it (at least 4, unique). */
    synchronized Artwork find(String idOrPrefix) {
        if (idOrPrefix == null || idOrPrefix.length() < 4) return null;
        String wanted = idOrPrefix.toLowerCase(Locale.ROOT);
        Artwork found = null;
        for (Artwork a : artworks.values()) if (a.id.toString().startsWith(wanted)) { if (found != null) return null; found = a; }
        return found;
    }

    /** Moderation order: most reports first, then newest. */
    synchronized List<Artwork> review() {
        List<Artwork> list = new ArrayList<>(artworks.values());
        list.sort(Comparator.comparingInt((Artwork a) -> a.reports.size()).reversed().thenComparing(Comparator.comparingLong((Artwork a) -> a.changed).reversed()));
        return list;
    }

    synchronized List<Artwork> queue(boolean approvals) {
        return artworks.values().stream().filter(a -> approvals ? !a.approved && a.submitted : !a.reports.isEmpty())
                .sorted(Comparator.comparingLong(a -> approvals ? a.changed : a.reports.values().iterator().next().at())).toList();
    }

    // ---- changes ----

    synchronized Outcome create(UUID artist, String artistName, String name, boolean unlimited, long now) {
        if (readOnly) return new Outcome(Result.UNAVAILABLE, null);
        if (bans.containsKey(artist)) return new Outcome(Result.BANNED, null);
        String clean = name == null ? "" : name.strip();
        if (!ExhibitionStore.text(clean, NAME_LENGTH, false)) return new Outcome(Result.INVALID, null);
        if (!unlimited && byArtist(artist).size() >= perPlayer) return new Outcome(Result.LIMIT, null);
        if (artworks.size() >= total) return new Outcome(Result.TOTAL_LIMIT, null);
        Artwork artwork = new Artwork(UUID.randomUUID(), artist, artistName, clean, now);
        artwork.canvas(new PaintCanvas(PaintPalette.WHITE));
        artworks.put(artwork.id, artwork);
        if (!saveIndex()) { artworks.remove(artwork.id); return new Outcome(Result.UNAVAILABLE, null); }
        return new Outcome(Result.SAVED, artwork);
    }

    /** Binds the artwork to its Bukkit map id (once, when its map is created). */
    synchronized Result bind(Artwork artwork, int mapId) {
        if (readOnly || artwork == null || artworks.get(artwork.id) != artwork) return Result.UNAVAILABLE;
        Artwork other = byMap.get(mapId);
        if (other != null && other != artwork) return Result.DUPLICATE;
        if (artwork.mapId >= 0) byMap.remove(artwork.mapId);
        artwork.mapId = mapId;
        byMap.put(mapId, artwork);
        return saveIndex() ? Result.SAVED : Result.PENDING;
    }

    synchronized Result rename(Artwork artwork, String name) {
        if (readOnly) return Result.UNAVAILABLE;
        if (artwork == null || artworks.get(artwork.id) != artwork) return Result.MISSING;
        String clean = name == null ? "" : name.strip();
        if (!ExhibitionStore.text(clean, NAME_LENGTH, false)) return Result.INVALID;
        artwork.name = clean;
        return saveIndex() ? Result.SAVED : Result.PENDING;
    }

    /** Saves after the caller changed flags (hidden, locked, copy, approved). */
    synchronized Result flags(Artwork artwork) {
        if (readOnly) return Result.UNAVAILABLE;
        if (artwork == null || artworks.get(artwork.id) != artwork) return Result.MISSING;
        return saveIndex() ? Result.SAVED : Result.PENDING;
    }

    synchronized Result report(Artwork artwork, UUID reporter, String reporterName, String reason, long now) {
        return report(artwork, reporter, reporterName, reason, now, false);
    }

    synchronized Result report(Artwork artwork, UUID reporter, String reporterName, String reason, long now, boolean published) {
        if (readOnly) return Result.UNAVAILABLE;
        if (artwork == null || artworks.get(artwork.id) != artwork) return Result.MISSING;
        String text = reason == null ? "" : reason.strip();
        if (!ExhibitionStore.text(text, REASON_LENGTH, true)) return Result.INVALID;
        if (artwork.reports.containsKey(reporter) || artwork.artist.equals(reporter)) return Result.DUPLICATE;
        {
            PaintCanvas current = published ? publishedPixels(artwork) : pixels(artwork);
            if (current == null || artwork.keepFile) return Result.UNAVAILABLE;
            try {
                Path snapshot = reportFile(artwork, reporter);
                Files.createDirectories(snapshot.getParent());
                files.write(snapshot, ArtworkPng.write(current.copy(), palette));
            } catch (IOException failure) { return Result.UNAVAILABLE; }
        }
        artwork.reports.put(reporter, new Artwork.Report(reporter, reporterName, text, now, true));
        return saveIndex() ? Result.SAVED : Result.PENDING;
    }

    synchronized boolean persistCurrent(Artwork art) {
        if (art.keepFile || readOnly) return false;
        // Publication must follow any older pixel writes already queued for this work.
        writePixels(art);
        java.util.concurrent.CompletableFuture.runAsync(() -> {}, writer).join();
        return !art.unsaved;
    }

    synchronized boolean publishPixels(Artwork art) {
        PaintCanvas current = pixels(art);
        if (art.keepFile) return false;
        try {
            Path directory = folder.resolve("approved");
            Files.createDirectories(directory);
            files.write(directory.resolve(art.id + ".png"), ArtworkPng.write(current.copy(), palette));
            art.publishedPicture = new PaintCanvas(current.copy(), PaintPalette.WHITE);
            art.publishedSnapshot = true;
            return true;
        } catch (IOException failure) { log.warning("Approved revision not saved: " + failure.getMessage()); return false; }
    }

    synchronized PaintCanvas publishedPixels(Artwork art) {
        if (art == null || !art.publishedSnapshot) return null;
        if (art.publishedPicture == null) try {
            art.publishedPicture = new PaintCanvas(ArtworkPng.read(Files.readAllBytes(folder.resolve("approved").resolve(art.id + ".png")), palette), PaintPalette.WHITE);
        } catch (IOException failure) { log.warning("Approved revision unavailable: " + failure.getMessage()); }
        return art.publishedPicture;
    }

    synchronized PaintCanvas reviewPixels(Artwork artwork) {
        if (artwork == null) return null;
        if (artwork.reports.isEmpty()) return pixels(artwork);
        return reviewPixels(artwork, artwork.reports.keySet().iterator().next());
    }

    private Path reportFile(Artwork artwork, UUID reporter) {
        return folder.resolve("reported").resolve(artwork.id.toString()).resolve(reporter + ".png");
    }

    synchronized PaintCanvas reviewPixels(Artwork artwork, UUID reporter) {
        if (artwork == null || !artwork.reports.containsKey(reporter)) return null;
        Path snapshot = reportFile(artwork, reporter);
        if (!artwork.reports.get(reporter).snapshot()) return pixels(artwork); // reports made before snapshots were introduced
        return artwork.reportedPictures.computeIfAbsent(reporter, id -> {
            try { return new PaintCanvas(ArtworkPng.read(Files.readAllBytes(snapshot), palette), PaintPalette.WHITE); }
            catch (IOException failure) { log.warning("Report snapshot unavailable: " + failure.getMessage()); return null; }
        });
    }

    synchronized Result clearReports(Artwork artwork) {
        if (readOnly) return Result.UNAVAILABLE;
        if (artwork == null || artworks.get(artwork.id) != artwork) return Result.MISSING;
        var reporters = Set.copyOf(artwork.reports.keySet());
        artwork.reportedPictures.clear();
        artwork.reports.clear();
        if (!saveIndex()) return Result.PENDING;
        for (UUID reporter : reporters) try { Files.deleteIfExists(reportFile(artwork, reporter)); }
        catch (IOException failure) { log.warning("Resolved report snapshot retained: " + failure.getMessage()); }
        return Result.SAVED;
    }

    /**
     * Removes the artwork from the index; its PNG is moved to {@code artworks/deleted/} (an admin can bring it back or
     * remove it). Copies hanging in frames show an empty canvas.
     */
    synchronized Result delete(Artwork artwork) {
        if (readOnly) return Result.UNAVAILABLE;
        if (artwork == null || artworks.get(artwork.id) != artwork) return Result.MISSING;
        Path archive = folder.resolve("deleted");
        try {
            PaintCanvas canvas = pixels(artwork);
            if (artwork.keepFile) return Result.UNAVAILABLE;
            Files.createDirectories(archive);
            files.write(archive.resolve(artwork.id + ".png"), ArtworkPng.write(canvas.copy(), palette));
            YamlConfiguration metadata = new YamlConfiguration();
            encode(metadata, "", artwork);
            files.write(archive.resolve(artwork.id + ".yml"), metadata);
        } catch (IOException failure) {
            log.warning("Archive failed for " + artwork.id + ": " + failure.getMessage());
            return Result.UNAVAILABLE;
        }
        artworks.remove(artwork.id);
        if (artwork.mapId >= 0) byMap.remove(artwork.mapId, artwork);
        if (!saveIndex()) {
            artworks.put(artwork.id, artwork);
            if (artwork.mapId >= 0) byMap.put(artwork.mapId, artwork);
            return Result.UNAVAILABLE;
        }
        writer.execute(() -> {
            try { Files.deleteIfExists(pixelFile(artwork)); }
            catch (IOException failure) { log.warning("Archived original retained: " + failure.getMessage()); }
        });
        return Result.SAVED;
    }

    synchronized List<String> archived(String prefix) {
        Path archive = folder.resolve("deleted");
        if (!Files.isDirectory(archive)) return List.of();
        try (var files = Files.list(archive)) {
            return files.map(path -> path.getFileName().toString()).filter(name -> name.endsWith(".yml") && name.startsWith(prefix))
                    .map(name -> name.substring(0, name.length() - 4)).filter(name -> find(name) == null).sorted().limit(50).toList();
        } catch (IOException failure) { return List.of(); }
    }

    synchronized Result restore(UUID id) {
        if (readOnly || artworks.containsKey(id)) return Result.UNAVAILABLE;
        Path archive = folder.resolve("deleted");
        try {
            YamlConfiguration meta = new YamlConfiguration();
            meta.load(archive.resolve(id + ".yml").toFile());
            Artwork art = decode(id.toString(), meta);
            if (art.mapId >= 0 && byMap.containsKey(art.mapId)) return Result.DUPLICATE;
            byte[] png = Files.readAllBytes(archive.resolve(id + ".png"));
            art.canvas(new PaintCanvas(ArtworkPng.read(png, palette), PaintPalette.WHITE));
            // Finish earlier moves and writes before publishing the restored index entry.
            java.util.concurrent.CompletableFuture.runAsync(() -> {}, writer).join();
            files.write(pixelFile(art), png);
            artworks.put(id, art);
            if (art.mapId >= 0) byMap.put(art.mapId, art);
            return saveIndex() ? Result.SAVED : Result.PENDING;
        } catch (Exception failure) {
            log.warning("Restore failed for " + id + ": " + failure.getMessage());
            return Result.UNAVAILABLE;
        }
    }

    synchronized Ban ban(UUID player) { return bans.get(player); }
    public synchronized Collection<Ban> bans() { return List.copyOf(bans.values()); }

    synchronized Result ban(UUID player, String name, String reason, String by, long now) {
        if (readOnly) return Result.UNAVAILABLE;
        String text = reason == null ? "" : reason.strip();
        if (!ExhibitionStore.text(text, REASON_LENGTH, true)) return Result.INVALID;
        bans.put(player, new Ban(player, name, text, by, now));
        return saveIndex() ? Result.SAVED : Result.PENDING;
    }

    synchronized Result unban(UUID player) {
        if (readOnly) return Result.UNAVAILABLE;
        if (bans.remove(player) == null) return Result.MISSING;
        return saveIndex() ? Result.SAVED : Result.PENDING;
    }

    synchronized int previewMap() { return previewMap; }
    synchronized void previewMap(int mapId) { previewMap = mapId; saveIndex(); }

    // ---- pixels ----

    Path pixelFile(Artwork artwork) { return folder.resolve(artwork.id + ".png"); }

    /** Loads the pixels once (a blank canvas when there is no file; a broken file is kept aside). Server thread. */
    synchronized PaintCanvas pixels(Artwork artwork) {
        if (artwork.loaded()) return artwork.canvas();
        Path file = pixelFile(artwork);
        PaintCanvas canvas = new PaintCanvas(PaintPalette.WHITE);
        if (!Files.notExists(file)) {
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
                artwork.keepFile = true;
                log.warning("Artwork " + artwork.id + " (" + artwork.name + "): its picture could not be read (" + failure.getMessage()
                        + "); original retained, editing disabled.");
            }
        }
        artwork.canvas(canvas);
        return canvas;
    }

    /** Encode on the server thread and clear the dirty revision after its atomic write completes. */
    synchronized void savePixels(Artwork artwork) { if (writePixels(artwork)) saveIndex(); }

    private boolean writePixels(Artwork artwork) {
        if (readOnly || artwork.keepFile || !artwork.loaded() || !artwork.unsaved || artwork.queuedRevision == artwork.revision || artworks.get(artwork.id) != artwork) return false;
        byte[] png;
        try { png = ArtworkPng.write(artwork.canvas().copy(), palette); }
        catch (IOException failure) { log.log(Level.WARNING, "Artwork " + artwork.id + " not saved", failure); return false; }
        Path file = pixelFile(artwork);
        long revision = artwork.revision;
        artwork.queuedRevision = revision;
        writer.execute(() -> {
            try {
                Files.createDirectories(folder);
                files.write(file, png);
                synchronized (artwork) {
                    artwork.persistedRevision = revision;
                    if (artwork.revision == revision) artwork.unsaved = false;
                }
                savedPixels.add(artwork.id);
            }
            catch (IOException failure) { if (artwork.queuedRevision == revision) artwork.queuedRevision = -1; log.warning("Artwork " + artwork.id + " (" + artwork.name + ") not saved: " + failure.getMessage()); }
        });
        return true;
    }

    /** Saves every artwork with unsaved pixels. */
    synchronized void saveAll() {
        boolean any = false;
        for (Artwork artwork : List.copyOf(artworks.values())) if (artwork.unsaved) any |= writePixels(artwork);
        if (any || indexPending) saveIndex();
    }

    // ---- index ----

    private static void encode(YamlConfiguration y, String p, Artwork a) {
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
        y.set(p + "published-snapshot", a.publishedSnapshot);
        y.set(p + "submitted", a.submitted);
        List<Map<String, Object>> reports = new ArrayList<>();
        for (Artwork.Report r : a.reports.values()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("by", r.reporter().toString()); row.put("name", r.reporterName()); row.put("reason", r.reason()); row.put("at", r.at()); row.put("snapshot", r.snapshot());
            reports.add(row);
        }
        y.set(p + "reports", reports);
    }

    private boolean saveIndex() {
        if (readOnly) return false;
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of("Vystorm Gallery artworks: painted pictures (pixels in artworks/<id>.png). Edit only while the server is stopped."));
        y.set("version", 1);
        if (previewMap >= 0) y.set("preview-map", previewMap);
        y.createSection("artworks");
        for (Artwork a : artworks.values()) {
            String p = "artworks." + a.id + ".";
            encode(y, p, a);
        }
        y.createSection("bans");
        for (Ban b : bans.values()) {
            String p = "bans." + b.player() + ".";
            y.set(p + "name", b.name()); y.set(p + "reason", b.reason()); y.set(p + "by", b.by()); y.set(p + "at", b.at());
        }
        byte[] bytes = y.saveToString().getBytes(StandardCharsets.UTF_8);
        try {
            Files.createDirectories(index.getParent());
            files.write(index, bytes);
            indexPending = false;
            pendingActions.clear();
            return true;
        } catch (IOException failure) {
            indexPending = true;
            log.warning("artworks.yml pending: " + failure.getMessage());
            return false;
        }
    }
}
