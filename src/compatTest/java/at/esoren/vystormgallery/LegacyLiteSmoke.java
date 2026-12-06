package at.esoren.vystormgallery;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Art;
import org.bukkit.entity.Painting;

/** Runs shipped Lite bytecode against the enum-based painting API without a server or Core. */
public final class LegacyLiteSmoke {
    public static void main(String[] args) throws Exception {
        try {
            Class.forName("Vystorm.vystorm_core.API");
            throw new AssertionError("Core present on the Lite classpath");
        } catch (ClassNotFoundException expected) { }
        GalleryBootstrap.class.getDeclaredMethods();
        LiteMode.class.getDeclaredMethods();
        List<Art> attempts = new ArrayList<>();
        Painting painting = (Painting) Proxy.newProxyInstance(Painting.class.getClassLoader(),
                new Class<?>[]{Painting.class}, (proxy, method, values) -> switch (method.getName()) {
                    case "getArt" -> Art.KEBAB;
                    case "setArt" -> {
                        if (!Boolean.FALSE.equals(values[1])) throw new AssertionError("Forced motif change");
                        attempts.add((Art) values[0]);
                        yield values[0] == Art.AZTEC;
                    }
                    default -> throw new AssertionError(method);
                });
        LiteMode.step(painting, List.of(Art.ALBAN, Art.KEBAB, Art.AZTEC), -1);
        if (!attempts.equals(List.of(Art.ALBAN, Art.AZTEC))) throw new AssertionError(attempts);
        System.out.println("Paper 1.20.6 without Core: Lite linkage, fit check and reverse scroll wrapping passed.");
    }
}
