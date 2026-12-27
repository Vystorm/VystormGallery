package at.esoren.vystormgallery;

import static org.junit.jupiter.api.Assertions.*;

import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderRanking;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderTesting;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.RankingSource;
import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.function.Function;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

/** The rankings gallery:votes and gallery:paintings in Core's placeholders (Core 0.67.0). */
class GalleryRankingsTest {
    private static final List<String> LANGUAGES = List.of("en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el");
    private static final Plugin GALLERY = PlaceholderTesting.plugin("VystormGallery");
    private static final UUID ALEX = UUID.nameUUIDFromBytes("alex".getBytes()), SAM = UUID.nameUUIDFromBytes("sam".getBytes()),
            KIM = UUID.nameUUIDFromBytes("kim".getBytes());
    private static final Function<UUID, String> NAMES = Map.of(ALEX, "Alex", SAM, "Sam", KIM, "Kim")::get;

    private static ExhibitionStore.Exhibition exhibition(UUID owner, String name, boolean published, int paintings, int votes) {
        List<ExhibitionStore.PaintingRef> refs = new ArrayList<>();
        for (int i = 0; i < paintings; i++) refs.add(new ExhibitionStore.PaintingRef(UUID.randomUUID(), UUID.randomUUID(), i, 64, 0, "minecraft:kebab"));
        Set<UUID> voters = new HashSet<>();
        for (int i = 0; i < votes; i++) voters.add(UUID.randomUUID());
        return new ExhibitionStore.Exhibition(UUID.randomUUID(), owner, name, name, "", published, refs, voters);
    }

    /** Alex: two published (5 + 3 votes, 4 + 2 paintings); Sam: one published (7 votes, 12 paintings) and one hidden (50 votes). */
    private static List<ExhibitionStore.Exhibition> fixture() {
        return List.of(exhibition(ALEX, "north", true, 4, 5), exhibition(ALEX, "south", true, 2, 3),
                exhibition(SAM, "hall", true, 12, 7), exhibition(SAM, "secret", false, 30, 50), exhibition(KIM, "draft", false, 1, 0));
    }

    private static Throwable declare(PlaceholderTesting placeholders, boolean coreHasRankings, boolean on, Collection<ExhibitionStore.Exhibition> exhibitions) {
        return GalleryPlugin.rankings(coreHasRankings, GALLERY, placeholders::placeholders, on, () -> exhibitions, NAMES, key -> "ref:" + key);
    }

    @Test void givenPublishedExhibitions_whenDeclared_thenVotesAndPaintingsAreRankedWithoutHiddenOnes() {
        PlaceholderTesting placeholders = PlaceholderTesting.detached();
        assertNull(declare(placeholders, true, true, fixture()));
        assertEquals(List.of("gallery:paintings", "gallery:votes"), placeholders.rankings().stream().map(PlaceholderRanking::id).sorted().toList());

        List<RankingSource.Row> votes = placeholders.top("gallery:votes", 10);
        assertEquals(List.of("Alex", "Sam"), votes.stream().map(RankingSource.Row::name).toList(), "Kim has only a hidden exhibition");
        assertEquals(List.of(ALEX, SAM), votes.stream().map(RankingSource.Row::player).toList());
        assertEquals(List.of(8.0, 7.0), votes.stream().map(RankingSource.Row::value).toList(), "the 50 votes of the hidden exhibition do not count");

        List<RankingSource.Row> paintings = placeholders.top("gallery:paintings", 10);
        assertEquals(List.of("Sam", "Alex"), paintings.stream().map(RankingSource.Row::name).toList());
        assertEquals(List.of(12.0, 6.0), paintings.stream().map(RankingSource.Row::value).toList());

        assertEquals("Alex", placeholders.resolve(null, "%vystorm_gallery_top_votes_1_name%"));
        assertEquals("8", placeholders.resolve(null, "%vystorm_gallery_top_votes_1_value%"));
        assertEquals("Alex", placeholders.resolve(null, "{gallery:top_paintings:2:name}"));
        assertEquals("", placeholders.resolve(null, "%vystorm_gallery_top_votes_3_name%"));
        assertEquals("ref:rankings.votes.label", placeholders.ranking("gallery:votes").orElseThrow().info().label());
        assertEquals("ref:rankings.paintings.description", placeholders.ranking("gallery:paintings").orElseThrow().info().description());
        assertEquals(List.of(), placeholders.warnings());
    }

    @Test void givenAnExhibitionPublishedLater_whenAskedAgain_thenTheRankingFollows() {
        List<ExhibitionStore.Exhibition> exhibitions = new ArrayList<>(fixture());
        PlaceholderTesting placeholders = PlaceholderTesting.detached();
        declare(placeholders, true, true, exhibitions);
        exhibitions.add(exhibition(KIM, "gallery", true, 40, 20));
        placeholders.advanceTicks(1);
        assertEquals("Kim", placeholders.resolve(null, "%vystorm_gallery_top_votes_1_name%"));
        assertEquals("40", placeholders.resolve(null, "%vystorm_gallery_top_paintings_1_raw%"));
    }

    @Test void givenExhibitionsSavedAndReadBack_whenDeclared_thenOfflineOwnersAreListed(@org.junit.jupiter.api.io.TempDir Path dir) {
        ExhibitionStore store = new ExhibitionStore(dir.resolve("exhibitions.yml"), java.util.logging.Logger.getAnonymousLogger(),
                Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT);
        assertEquals(ExhibitionStore.Result.SAVED, store.create(SAM, "hall"));
        UUID id = store.own(SAM, "hall").id();
        assertEquals(ExhibitionStore.Result.SAVED, store.painting(SAM, id, new ExhibitionStore.PaintingRef(UUID.randomUUID(), UUID.randomUUID(), 1, 2, 3, "minecraft:kebab"), true));
        assertEquals(ExhibitionStore.Result.SAVED, store.publish(SAM, id, true));
        ExhibitionStore again = new ExhibitionStore(dir.resolve("exhibitions.yml"), java.util.logging.Logger.getAnonymousLogger(),
                Vystorm.vystorm_core._coreMethods.dataStorage.AtomicFilesInterface.DEFAULT);
        PlaceholderTesting placeholders = PlaceholderTesting.detached();
        declare(placeholders, true, true, again.all());
        assertEquals("Sam", placeholders.resolve(null, "%vystorm_gallery_top_paintings_1_name%"));
        assertEquals("1", placeholders.resolve(null, "%vystorm_gallery_top_paintings_1_raw%"));
    }

    @Test void givenTheSwitchOff_whenDeclared_thenNothingIsOfferedAndTurnedOffRankingsAreRemoved() {
        PlaceholderTesting placeholders = PlaceholderTesting.detached();
        assertNull(declare(placeholders, true, false, fixture()));
        assertTrue(placeholders.rankings().isEmpty());
        assertNull(declare(placeholders, true, true, fixture()));
        assertEquals(2, placeholders.rankings().size());
        assertNull(declare(placeholders, true, false, fixture()));   // reload with rankings.enabled: false
        assertTrue(placeholders.rankings().isEmpty());

        assertTrue(Feature.Switches.without().on(Feature.RANKINGS));
        assertFalse(Feature.Switches.without(Feature.RANKINGS).on(Feature.RANKINGS));
        assertFalse(Feature.Switches.without(Feature.GALLERY).on(Feature.RANKINGS), "gallery.enabled is the master switch");
    }

    @Test void givenACoreWithoutRankings_whenApplied_thenNothingIsDeclaredAndNothingThrows() {
        assertNull(GalleryPlugin.rankings(false, GALLERY, () -> { throw new AssertionError("an older Core must not be asked"); }, true, GalleryRankingsTest::fixture, NAMES, key -> key));
        assertInstanceOf(NoClassDefFoundError.class,
                GalleryPlugin.rankings(true, GALLERY, () -> { throw new NoClassDefFoundError("RankingInfo"); }, true, GalleryRankingsTest::fixture, NAMES, key -> key));
        PlaceholderTesting taken = PlaceholderTesting.detached();
        taken.register(PlaceholderTesting.plugin("SomeoneElse"), "gallery");
        assertInstanceOf(IllegalStateException.class, declare(taken, true, true, fixture()));
        assertTrue(taken.rankings().isEmpty());
    }

    @Test void givenNoExhibitionsYet_whenAsked_thenTheRankingsAreEmpty() {
        assertEquals(List.of(), GalleryRankings.top(null, e -> 1, NAMES, 10));
        assertEquals(List.of(), GalleryRankings.top(List.of(), e -> 1, NAMES, 10));
        // an owner whose name is not known shows an empty name instead of reading a player file
        assertEquals("", GalleryRankings.top(List.of(exhibition(UUID.randomUUID(), "x", true, 1, 1)), e -> 1, NAMES, 10).getFirst().name());
    }

    @Test void givenEveryLanguage_whenRead_thenBothRankingsHaveALabelAndADescription() {
        for (String code : LANGUAGES) {
            YamlConfiguration lang = YamlConfiguration.loadConfiguration(new File("src/main/resources/lang/" + code + ".yml"));
            for (String key : List.of("votes", "paintings")) {
                assertFalse(lang.getString("rankings." + key + ".label", "").isBlank(), code + " " + key);
                assertFalse(lang.getString("rankings." + key + ".description", "").isBlank(), code + " " + key);
            }
            assertFalse(lang.getString(Feature.RANKINGS.label(), "").isBlank(), code);
            assertFalse(lang.getString(Feature.RANKINGS.description(), "").isBlank(), code);
        }
        YamlConfiguration config = YamlConfiguration.loadConfiguration(new File("src/main/resources/config.yml"));
        assertTrue(config.getBoolean("rankings.enabled", false), "on by default");
        assertEquals("0.91.0", GalleryPlugin.MIN_CORE, "the minimum Core version stays");
    }

    /** Only GalleryRankings may name Core's ranking types: on an older Core a class that does fails to load. */
    @Test void givenTheSources_whenRead_thenOnlyGalleryRankingsNamesCoresRankingTypes() throws Exception {
        List<String> offending = new ArrayList<>();
        try (var files = Files.walk(Path.of("src/main/java"))) {
            for (Path file : files.filter(p -> p.toString().endsWith(".java")).toList()) {
                if (file.getFileName().toString().equals("GalleryRankings.java")) continue;
                String text = Files.readString(file);
                for (String type : List.of("RankingInfo", "RankingSource", "PlaceholderRanking", "removeRanking"))
                    if (java.util.regex.Pattern.compile("\\b" + type + "\\b").matcher(text).find()) offending.add(file.getFileName() + ": " + type);
            }
        }
        assertEquals(List.of(), offending);
    }
}
