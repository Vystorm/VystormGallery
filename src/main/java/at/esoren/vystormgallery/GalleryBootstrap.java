package at.esoren.vystormgallery;

import org.bukkit.plugin.java.JavaPlugin;

/** Bukkit entry point. Checks the Core version and starts the Core-backed implementation. */
public final class GalleryBootstrap extends JavaPlugin {
    static final String MIN_CORE = "0.66.0";
    private Object delegate;
    private Runnable disable;

    /** Returns the Core-backed implementation, or null before it started or after shutdown. */
    public Object fullPlugin() {
        return delegate;
    }

    @Override public void onEnable() {
        if (!Vystorm.vystorm_core.CoreApi.atLeast(MIN_CORE)) {
            getLogger().severe("Vystorm Core " + MIN_CORE + " or newer is required; please update Core first.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        GalleryPlugin full = new GalleryPlugin(this);
        delegate = full;
        disable = full::onDisable;
        full.onEnable();
    }

    @Override public void onDisable() {
        delegate = null;
        if (disable != null) disable.run();
        disable = null;
    }
}
