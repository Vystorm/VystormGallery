package at.esoren.vystormgallery;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Art;
import org.bukkit.GameMode;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.entity.Painting;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

final class LiteMode implements Listener {
    static final String NOTICE = "Running in Lite mode. Install Vystorm Core for menus, settings and more: https://www.spigotmc.org/resources/vystorm-core.139848/";
    private record Session(UUID painting, long started) {}
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final Plugin plugin;
    private final NamespacedKey ownerKey;
    private final ProtectionProbe.Sealer sealer = new ProtectionProbe.Sealer();

    LiteMode(Plugin plugin) {
        this.plugin = plugin;
        ownerKey = new NamespacedKey(plugin, "owner");
    }

    void enable() {
        plugin.getServer().getPluginManager().registerEvents(this, plugin);
        plugin.getLogger().info(NOTICE);
    }

    @EventHandler public void join(PlayerJoinEvent event) {
        if (event.getPlayer().isOp()) event.getPlayer().sendMessage(NOTICE);
    }

    @EventHandler public void quit(PlayerQuitEvent event) {
        sessions.remove(event.getPlayer().getUniqueId());
    }

    private boolean eligible(Player player, Painting painting) {
        return player.hasPermission("vystormgallery.use") && player.getGameMode() != GameMode.SPECTATOR
                && player.getInventory().getItemInMainHand().getType().isAir()
                && Cycle.canEdit(painting.getPersistentDataContainer().get(ownerKey, PersistentDataType.STRING),
                        player.getUniqueId().toString(), player.hasPermission("vystormgallery.bypass"));
    }

    private boolean allowed(Player player, Painting painting) {
        var manager = plugin.getServer().getPluginManager();
        // Check protections registered after Gallery before sealing the synthetic click.
        HandlerList.unregisterAll(sealer);
        manager.registerEvents(sealer, plugin);
        HandlerList.unregisterAll(sealer);
        plugin.getServer().getPluginManager().registerEvents(sealer, plugin);
        ProtectionProbe probe = new ProtectionProbe(player, painting);
        manager.callEvent(probe);
        return probe.allowed();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void click(PlayerInteractEntityEvent event) {
        if (event instanceof ProtectionProbe || event.getHand() != EquipmentSlot.HAND
                || !(event.getRightClicked() instanceof Painting painting)) return;
        Player player = event.getPlayer();
        if (!eligible(player, painting) || !allowed(player, painting)) return;
        event.setCancelled(true);
        UUID id = player.getUniqueId();
        Session last = sessions.remove(id);
        if (player.isSneaking()) flip(painting, 1);
        else if (last == null || !last.painting().equals(painting.getUniqueId()) || expired(last)) {
            sessions.put(id, new Session(painting.getUniqueId(), System.nanoTime()));
            player.sendMessage("Scroll to change the painting. Look away or right-click again to keep it.");
        } else player.sendMessage("Painting kept.");
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void move(org.bukkit.event.player.PlayerMoveEvent event) {
        Player player = event.getPlayer();
        Session session = sessions.get(player.getUniqueId());
        var to = event.getTo();
        if (session == null || to == null) return;
        var eye = to.clone().add(0, player.getEyeHeight(), 0);
        if (expired(session) || !PaintingSight.hits(player, eye, session.painting(), 8))
            sessions.remove(player.getUniqueId());
    }

    private static boolean expired(Session session) {
        return System.nanoTime() - session.started() > 20_000_000_000L;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void scroll(PlayerItemHeldEvent event) {
        Player player = event.getPlayer();
        UUID id = player.getUniqueId();
        Session session = sessions.remove(id);
        int direction = Cycle.scroll(event.getPreviousSlot(), event.getNewSlot());
        if (session == null || direction == 0 || expired(session)) return;
        if (!(plugin.getServer().getEntity(session.painting()) instanceof Painting painting)
                || !painting.isValid() || !player.getWorld().equals(painting.getWorld())
                || painting.getLocation().distanceSquared(player.getLocation()) > 64
                || !PaintingSight.hits(player, player.getEyeLocation(), session.painting(), 8)
                || !eligible(player, painting) || !allowed(player, painting)) return;
        event.setCancelled(true);
        sessions.put(id, new Session(session.painting(), System.nanoTime()));
        flip(painting, direction);
    }

    private static void flip(Painting painting, int direction) {
        step(painting, Registry.ART.stream().toList(), direction);
    }

    static void step(Painting painting, List<Art> motifs, int direction) {
        int current = motifs.indexOf(painting.getArt());
        for (int offset = 1; offset < motifs.size(); offset++) {
            Art candidate = motifs.get(Cycle.step(current, motifs.size(), offset * direction));
            if (painting.setArt(candidate, false)) return;
        }
    }
}
