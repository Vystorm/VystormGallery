package at.esoren.vystormgallery;

import java.util.regex.Pattern;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;

/** Selects a mode before loading any of the Core-backed listeners. */
public final class GalleryBootstrap extends JavaPlugin {
    static final String MIN_CORE = "0.66.0";
    private static final Pattern VERSION = Pattern.compile("(\\d+)\\.(\\d+)(?:\\.(\\d+))?(?:[-+].+)?");
    private Object delegate;
    private Runnable disable;

    /** Returns the Core-backed implementation, or null in Lite mode or after shutdown. */
    public Object fullPlugin() {
        return delegate;
    }

    @Override public void onEnable() {
        Plugin core = getServer().getPluginManager().getPlugin("vystorm_core");
        if (core != null && core.isEnabled() && supported(core.getDescription().getVersion())) {
            GalleryPlugin full = new GalleryPlugin(this);
            delegate = full;
            disable = full::onDisable;
            full.onEnable();
        } else {
            new LiteMode(this).enable();
        }
    }

    static boolean supported(String version) {
        var match = VERSION.matcher(version);
        if (!match.matches()) return false;
        String[] minimum = MIN_CORE.split("\\.");
        for (int i = 0; i < minimum.length; i++) {
            String part = match.group(i + 1);
            int cmp = new java.math.BigInteger(part == null ? "0" : part)
                    .compareTo(new java.math.BigInteger(minimum[i]));
            if (cmp != 0) return cmp > 0;
        }
        return true;
    }

    @Override public void onDisable() {
        delegate = null;
        if (disable != null) disable.run();
        disable = null;
    }
}
