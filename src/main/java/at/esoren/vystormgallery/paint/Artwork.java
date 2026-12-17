package at.esoren.vystormgallery.paint;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * One player-painted picture: a 1x1 map (128x128 palette indices) shown in item frames. Metadata lives in
 * {@code artworks.yml}, the pixels in {@code artworks/<id>.png}. Server thread only.
 * <p>
 * Internal, not API: public only so that the gallery root package (exhibitions, motif names) can read it.
 */
public final class Artwork implements EaselPen.Target {
    /** One report by one player (a player reports an artwork at most once). */
    record Report(UUID reporter, String reporterName, String reason, long at, boolean snapshot) {}

    public final UUID id;
    final UUID artist;
    public String artistName;
    public String name;
    final long created;
    long changed;
    /** The Bukkit map id showing this artwork; -1 before it has one. */
    int mapId = -1;
    boolean hidden, locked, copyAllowed, approved = true;
    final Map<UUID, Report> reports = new LinkedHashMap<>();

    private PaintCanvas canvas;
    PaintCanvas publishedPicture;
    final Map<UUID, PaintCanvas> reportedPictures = new LinkedHashMap<>();
    boolean publishedSnapshot, submitted = true;
    private PaintHistory history;
    /** The picture file could not be read or kept aside: never written over during this run. */
    boolean keepFile;
    /** Pixels changed since the last save. */
    volatile boolean unsaved;
    volatile long revision;
    volatile long queuedRevision = -1;
    volatile long persistedRevision;

    public Artwork(UUID id, UUID artist, String artistName, String name, long created) {
        this.id = id; this.artist = artist; this.artistName = artistName; this.name = name; this.created = created; this.changed = created;
    }

    /** "1x1": the size in maps (only 1x1 in this version). */
    String size() { return "1x1"; }

    boolean loaded() { return canvas != null; }

    /** The pixels; the store loads them before anyone paints or a renderer draws. */
    @Override public PaintCanvas canvas() {
        if (canvas == null) canvas = new PaintCanvas(PaintPalette.WHITE);
        return canvas;
    }

    void canvas(PaintCanvas loaded) { canvas = loaded; }

    @Override public PaintHistory history() {
        if (history == null) history = new PaintHistory();
        return history;
    }

    @Override public synchronized void changed() { revision++; unsaved = true; changed = System.currentTimeMillis(); }

    /** Shown to everybody (not hidden, and approved when approval is required). */
    public boolean publicFor(boolean approvalRequired) { return !hidden && (approved || publishedSnapshot || !approvalRequired); }

    public String shortId() { return id.toString().substring(0, 8); }
}
