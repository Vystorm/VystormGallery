package at.esoren.vystormgallery;

import static org.junit.jupiter.api.Assertions.assertEquals;

import Vystorm.vystorm_core.lang.Lang;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** The two toggle status lines that used to be literals render byte-identical from every bundle. */
class StatusLinesLangTest {
    private static Lang bundle(String name) throws IOException {
        String text = Files.readString(Path.of("src/main/resources/lang/" + name + ".yml"), StandardCharsets.UTF_8);
        return Lang.create("VystormGallery", Map.of(name, text));
    }

    @ParameterizedTest
    @ValueSource(strings = {"en", "de", "fr", "es", "it", "pt_br", "ru", "zh_cn", "nl", "pl", "id", "ja", "ko", "tr", "vi", "el"})
    void givenStatusKeys_whenRendered_thenSameAsTheFormerLiterals(String name) throws IOException {
        Lang lang = bundle(name);
        for (String state : new String[] {"✓", "✗"}) {
            assertEquals("/vgallery autoselect · " + state, lang.plain(name, "qol.autoselect-status", "state", state));
            assertEquals("/vgallery exhibitions quiet · " + state, lang.plain(name, "qol.quiet-status", "state", state));
        }
    }
}
