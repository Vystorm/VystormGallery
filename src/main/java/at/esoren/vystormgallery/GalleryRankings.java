package at.esoren.vystormgallery;

import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderInterface;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.PlaceholderNamespace;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.RankingInfo;
import Vystorm.vystorm_core._advancedMethods.placeholderHandler.RankingSource;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.function.ToIntFunction;
import java.util.function.UnaryOperator;
import org.bukkit.plugin.Plugin;

/**
 * The rankings of Vystorm Gallery in Core's placeholders (Core 0.67.0, capability {@code placeholder-rankings}):
 * {@code gallery:votes} (votes a player's published exhibitions received) and {@code gallery:paintings} (paintings
 * shown in them). Both are counted from {@code exhibitions.yml}, which already keeps owner, paintings and votes, so
 * offline players are listed from the first start. Hidden exhibitions never count; no title or position is shown.
 *
 * <p>This is the only class that names Core's ranking types. An older Core lacks them, so it is only touched after
 * {@code CoreApi.has("placeholder-rankings")} ({@link GalleryPlugin#rankings}).
 */
final class GalleryRankings {
    static final String VOTES = "votes", PAINTINGS = "paintings";

    private GalleryRankings() {}

    /** Declares both rankings when {@code on}, otherwise removes them (switch turned off by a reload). */
    static void apply(Plugin plugin, PlaceholderInterface registry, boolean on, Supplier<Collection<ExhibitionStore.Exhibition>> exhibitions,
                      Function<UUID, String> names, UnaryOperator<String> ref) {
        if (!on) {
            registry.namespace(GalleryPlaceholders.NAMESPACE).ifPresent(ns -> { ns.removeRanking(VOTES); ns.removeRanking(PAINTINGS); });
            return;
        }
        PlaceholderNamespace ns = registry.register(plugin, GalleryPlaceholders.NAMESPACE);
        ns.ranking(VOTES, RankingInfo.of(ref.apply("rankings.votes.label"), ref.apply("rankings.votes.description")),
                n -> top(exhibitions.get(), e -> e.votes().size(), names, n));
        ns.ranking(PAINTINGS, RankingInfo.of(ref.apply("rankings.paintings.label"), ref.apply("rankings.paintings.description")),
                n -> top(exhibitions.get(), e -> e.paintings().size(), names, n));
    }

    /** The best {@code n} owners by the summed {@code value} of their published exhibitions, ties by name; from memory. */
    static List<RankingSource.Row> top(Collection<ExhibitionStore.Exhibition> exhibitions, ToIntFunction<ExhibitionStore.Exhibition> value,
                                       Function<UUID, String> names, int n) {
        if (exhibitions == null) return List.of();
        Map<UUID, Integer> sums = new LinkedHashMap<>();
        for (ExhibitionStore.Exhibition exhibition : exhibitions) {
            if (!exhibition.published()) continue;
            sums.merge(exhibition.owner(), value.applyAsInt(exhibition), Integer::sum);
        }
        List<RankingSource.Row> rows = new ArrayList<>(sums.size());
        sums.forEach((owner, sum) -> {
            String name = names.apply(owner);
            rows.add(new RankingSource.Row(owner, name == null ? "" : name, sum));
        });
        rows.sort(Comparator.comparingDouble(RankingSource.Row::value).reversed().thenComparing(row -> row.name().toLowerCase(Locale.ROOT)));
        return rows.size() > n ? List.copyOf(rows.subList(0, n)) : rows;
    }
}
