package at.esoren.vystormgallery;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.logging.Logger;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ArtworkStoreTest {
    @TempDir Path dir;
    final UUID alice = UUID.randomUUID(), bob = UUID.randomUUID();

    ArtworkStore store() {
        ArtworkStore store = new ArtworkStore(dir, Logger.getAnonymousLogger(), AtomicFilesInterface.DEFAULT, Runnable::run);
        store.load();
        return store;
    }

    @Test
    void givenAllColours_whenWrittenAsIndexedPngAndReadBack_thenEveryPixelIsIdentical() throws Exception {
        byte[] pixels = new byte[PaintCanvas.PIXELS];
        List<Byte> order = PaintPalette.DEFAULT.hueOrder();
        for (int i = 0; i < pixels.length; i++) pixels[i] = order.get(i % order.size());
        byte[] png = ArtworkPng.write(pixels, PaintPalette.DEFAULT);
        assertArrayEquals(pixels, ArtworkPng.read(png, PaintPalette.DEFAULT));
        byte[] blank = ArtworkPng.write(new PaintCanvas(PaintPalette.WHITE).copy(), PaintPalette.DEFAULT);
        Random random = new Random(7);
        byte[] noise = new byte[PaintCanvas.PIXELS];
        for (int i = 0; i < noise.length; i++) noise[i] = order.get(random.nextInt(order.size()));
        byte[] worst = ArtworkPng.write(noise, PaintPalette.DEFAULT);
        System.out.println("artwork PNG bytes: blank " + blank.length + ", all colours cycling " + png.length + ", random noise " + worst.length);
        assertTrue(blank.length < 2_000, "blank " + blank.length);
        assertTrue(worst.length < 20_000, "worst case " + worst.length);
    }

    @Test
    void givenAPngSavedByAnImageEditor_whenRead_thenColoursMapToTheNearestMapColour() throws Exception {
        BufferedImage rgb = new BufferedImage(128, 128, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 128; y++) for (int x = 0; x < 128; x++) rgb.setRGB(x, y, 0xFF000000 | (x < 64 ? 0xFF0000 : 0x4040FF));
        rgb.setRGB(0, 0, 0x00000000);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(rgb, "png", out);
        byte[] pixels = ArtworkPng.read(out.toByteArray(), PaintPalette.DEFAULT);
        assertEquals(18, pixels[1]);
        assertEquals(50, pixels[100]);
        assertEquals(PaintPalette.WHITE, pixels[0], "transparent becomes the background");
        BufferedImage wrong = new BufferedImage(64, 64, BufferedImage.TYPE_INT_RGB);
        ByteArrayOutputStream small = new ByteArrayOutputStream();
        ImageIO.write(wrong, "png", small);
        assertThrows(java.io.IOException.class, () -> ArtworkPng.read(small.toByteArray(), PaintPalette.DEFAULT));
    }

    @Test
    void givenArtworks_whenSavedAndLoadedAgain_thenMetadataReportsBansAndPixelsSurvive() {
        ArtworkStore store = store();
        Artwork house = store.create(alice, "Alice", "Little house", false, 1000).artwork();
        assertEquals(ArtworkStore.Result.SAVED, store.bind(house, 42));
        house.canvas().begin();
        house.canvas().line(0, 0, 127, 127, 3, (byte) 18);
        house.canvas().end();
        house.changed();
        house.copyAllowed = true; house.locked = true; house.approved = false;
        store.flags(house);
        assertEquals(ArtworkStore.Result.SAVED, store.report(house, bob, "Bob", "rude words", 2000));
        assertEquals(ArtworkStore.Result.DUPLICATE, store.report(house, bob, "Bob", "again", 2001));
        assertEquals(ArtworkStore.Result.DUPLICATE, store.report(house, alice, "Alice", "own", 2002), "artists cannot report their own artwork");
        assertEquals(ArtworkStore.Result.SAVED, store.ban(bob, "Bob", "spam", "Console", 3000));
        store.previewMap(7);
        store.savePixels(house);
        assertFalse(house.unsaved);
        byte[] painted = house.canvas().copy();

        ArtworkStore again = store();
        Artwork loaded = again.get(house.id);
        assertNotNull(loaded);
        assertEquals("Little house", loaded.name);
        assertEquals(42, loaded.mapId);
        assertSame(loaded, again.byMap(42));
        assertTrue(loaded.copyAllowed && loaded.locked && !loaded.approved && !loaded.hidden);
        assertEquals("rude words", loaded.reports.get(bob).reason());
        assertEquals("spam", again.ban(bob).reason());
        assertEquals(7, again.previewMap());
        assertFalse(loaded.loaded(), "pixels are read only when needed");
        assertArrayEquals(painted, again.pixels(loaded).pixels());
        assertSame(loaded, again.find(house.id.toString().substring(0, 6)));
        assertNull(again.find("abc"), "too short");
    }

    @Test
    void givenLimits_whenCreating_thenThePerPlayerAndServerLimitsAndBansRefuse() {
        ArtworkStore store = store();
        store.limits(2, 3);
        assertEquals(ArtworkStore.Result.SAVED, store.create(alice, "Alice", "One", false, 1).result());
        assertEquals(ArtworkStore.Result.SAVED, store.create(alice, "Alice", "Two", false, 2).result());
        assertEquals(ArtworkStore.Result.LIMIT, store.create(alice, "Alice", "Three", false, 3).result());
        assertEquals(ArtworkStore.Result.SAVED, store.create(alice, "Alice", "Three", true, 3).result(), "unlimited permission");
        assertEquals(ArtworkStore.Result.TOTAL_LIMIT, store.create(bob, "Bob", "First", false, 4).result());
        store.limits(5, 10);
        assertEquals(ArtworkStore.Result.INVALID, store.create(bob, "Bob", " ", false, 5).result());
        assertEquals(ArtworkStore.Result.INVALID, store.create(bob, "Bob", "x".repeat(33), false, 5).result());
        assertEquals(ArtworkStore.Result.INVALID, store.create(bob, "Bob", "colour §c code", false, 5).result());
        store.ban(bob, "Bob", "", "Console", 6);
        assertEquals(ArtworkStore.Result.BANNED, store.create(bob, "Bob", "Nope", false, 7).result());
        assertEquals(ArtworkStore.Result.SAVED, store.unban(bob));
        assertEquals(ArtworkStore.Result.SAVED, store.create(bob, "Bob", "Now", false, 8).result());
        assertEquals(3, store.byArtist(alice).size());
    }

    @Test
    void givenADeletedArtwork_whenDeleted_thenItsPictureIsMovedAsideAndTheMapIsFree() throws Exception {
        ArtworkStore store = store();
        Artwork art = store.create(alice, "Alice", "Gone", false, 1).artwork();
        store.bind(art, 5);
        art.changed();
        store.savePixels(art);
        assertTrue(Files.isRegularFile(store.pixelFile(art)));
        assertEquals(ArtworkStore.Result.SAVED, store.delete(art));
        assertFalse(Files.exists(store.pixelFile(art)));
        assertTrue(Files.isRegularFile(dir.resolve("artworks/deleted/" + art.id + ".png")));
        assertNull(store.byMap(5));
        assertNull(store().get(art.id));
    }

    @Test
    void givenABrokenIndex_whenLoaded_thenItIsKeptAsideAndNothingIsSavedOverIt() throws Exception {
        Files.writeString(dir.resolve("artworks.yml"), "artworks: [ unclosed");
        ArtworkStore store = store();
        assertTrue(store.readOnly());
        assertEquals(ArtworkStore.Result.UNAVAILABLE, store.create(alice, "Alice", "New", false, 1).result());
        try (var listing = Files.list(dir)) {
            assertTrue(listing.anyMatch(p -> p.getFileName().toString().startsWith("artworks.yml.broken-")));
        }
        assertFalse(Files.exists(dir.resolve("artworks.yml")), "not written again");
    }

    @Test
    void givenABrokenPicture_whenLoaded_thenItIsKeptAsideAndTheArtworkStartsBlank() throws Exception {
        ArtworkStore store = store();
        Artwork art = store.create(alice, "Alice", "Broken", false, 1).artwork();
        Files.createDirectories(store.pixelFile(art).getParent());
        Files.write(store.pixelFile(art), new byte[]{1, 2, 3});
        ArtworkStore again = store();
        PaintCanvas canvas = again.pixels(again.get(art.id));
        assertEquals(16384, PaintCanvasTest.count(canvas, PaintPalette.WHITE));
        try (var listing = Files.list(store.pixelFile(art).getParent())) {
            assertTrue(listing.anyMatch(p -> p.getFileName().toString().startsWith(art.id + ".png.broken-")));
        }
    }

    @Test
    void givenReports_whenReviewed_thenMostReportedComeFirstThenNewest() {
        ArtworkStore store = store();
        Artwork old = store.create(alice, "Alice", "Old", false, 1).artwork();
        Artwork fresh = store.create(alice, "Alice", "Fresh", false, 2).artwork();
        Artwork reported = store.create(alice, "Alice", "Reported", false, 3).artwork();
        old.changed = 10; fresh.changed = 20; reported.changed = 5;
        store.report(reported, bob, "Bob", "", 30);
        assertEquals(List.of(reported, fresh, old), store.review());
    }
}
