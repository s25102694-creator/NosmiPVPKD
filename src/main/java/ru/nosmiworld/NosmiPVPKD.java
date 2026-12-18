package ru.nosmiworld;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class NosmiPVPKD extends JavaPlugin implements Listener {

    private final Map<UUID, Long> pvpTimers = new ConcurrentHashMap<>();
    private final Set<Material> specialItems = new HashSet<>();
    private final Set<String> allowedCommands = new HashSet<>();
    private static final Pattern HEX_PATTERN = Pattern.compile("&#([A-Fa-f0-9]{6})");

    @Override
    public void onEnable() {
        saveDefaultConfig();
        loadSettings();
        Bukkit.getPluginManager().registerEvents(this, this);

        Bukkit.getScheduler().runTaskTimer(this, () -> {
            long now = System.currentTimeMillis();
            Iterator<Map.Entry<UUID, Long>> it = pvpTimers.entrySet().iterator();
            while (it.hasNext()) {
                Map.Entry<UUID, Long> entry = it.next();
                Player player = Bukkit.getPlayer(entry.getKey());
                if (player == null || !player.isOnline()) {
                    it.remove();
                    continue;
                }
                long leftMillis = entry.getValue() - now;
                if (leftMillis <= 0) {
                    it.remove();
                    player.sendMessage(color(getConfig().getString("messages.exit-pvp", "")));
                } else {
                    String sec = String.format(Locale.US, "%.1f", leftMillis / 1000.0);
                    String bar = getConfig().getString("messages.actionbar", "").replace("%time%", sec);
                    player.sendActionBar(color(bar));
                }
            }
        }, 2L, 2L);

        getLogger().info("NosmiPVPKD v1.0 успешно запущен!");
    }

    private void loadSettings() {
        reloadConfig();
        specialItems.clear();
        for (String matName : getConfig().getStringList("special-items")) {
            Material mat = Material.matchMaterial(matName.toUpperCase());
            if (mat != null) specialItems.add(mat);
        }
        allowedCommands.clear();
        for (String cmd : getConfig().getStringList("allowed-commands")) {
            allowedCommands.add(cmd.toLowerCase().replace("/", ""));
        }
    }

    public void tagPlayer(Player player) {
        if (player.isOp() || player.hasPermission("nosmipvpkd.bypass")) return;

        int seconds = getConfig().getInt("pvp-time", 15);
        boolean wasInPvp = isInPvp(player);
        pvpTimers.put(player.getUniqueId(), System.currentTimeMillis() + (seconds * 1000L));

        if (getConfig().getBoolean("disable-fly", true) && (player.isFlying() || player.getAllowFlight())) {
            player.setFlying(false);
            player.setAllowFlight(false);
        }
        if (getConfig().getBoolean("disable-creative", true) && player.getGameMode() == GameMode.CREATIVE) {
            player.setGameMode(GameMode.SURVIVAL);
        }

        if (!wasInPvp) {
            String msg = getConfig().getString("messages.enter-pvp", "").replace("%time%", String.valueOf(seconds));
            player.sendMessage(color(msg));
        }
    }

    public boolean isInPvp(Player player) {
        Long end = pvpTimers.get(player.getUniqueId());
        if (end == null) return false;
        if (System.currentTimeMillis() >= end) {
            pvpTimers.remove(player.getUniqueId());
            return false;
        }
        return true;
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim)) return;
        Player attacker = null;

        if (event.getDamager() instanceof Player p) {
            attacker = p;
        } else if (event.getDamager() instanceof Projectile proj && proj.getShooter() instanceof Player p) {
            attacker = p;
        }

        if (attacker != null && !attacker.equals(victim)) {
            tagPlayer(victim);
            tagPlayer(attacker);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onUseSpecialItem(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_AIR && event.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        if (event.getItem() == null) return;

        if (specialItems.contains(event.getItem().getType())) {
            tagPlayer(event.getPlayer());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent event) {
        Player player = event.getPlayer();
        if (player.isOp() || player.hasPermission("nosmipvpkd.bypass")) return;
        if (!isInPvp(player)) return;

        String raw = event.getMessage().substring(1).trim();
        String baseCmd = raw.split(" ")[0].toLowerCase();
        if (baseCmd.contains(":")) {
            baseCmd = baseCmd.split(":")[1];
        }

        if (!allowedCommands.contains(baseCmd)) {
            event.setCancelled(true);
            long left = (pvpTimers.get(player.getUniqueId()) - System.currentTimeMillis()) / 1000L + 1;
            String msg = getConfig().getString("messages.command-blocked", "").replace("%time%", String.valueOf(left));
            player.sendMessage(color(msg));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (isInPvp(player)) {
            pvpTimers.remove(player.getUniqueId());
            if (getConfig().getBoolean("kill-on-quit", true)) {
                player.setHealth(0.0);
                String bc = getConfig().getString("messages.quit-broadcast", "").replace("%player%", player.getName());
                Bukkit.broadcast(color(bc));
            }
        }
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent event) {
        pvpTimers.remove(event.getEntity().getUniqueId());
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length > 0 && args[0].equalsIgnoreCase("reload")) {
            loadSettings();
            sender.sendMessage(color("&#00FF80[NosmiPVPKD] &fКонфигурация перезагружена!"));
            return true;
        }
        sender.sendMessage(color("&#FF0055[NosmiPVPKD] &fИспользуйте: &#FFAA00/nosmipvpkd reload"));
        return true;
    }

    private Component color(String text) {
        if (text == null || text.isEmpty()) return Component.empty();
        Matcher matcher = HEX_PATTERN.matcher(text);
        StringBuilder buffer = new StringBuilder();
        while (matcher.find()) {
            String hex = matcher.group(1);
            StringBuilder replacement = new StringBuilder("§x");
            for (char c : hex.toCharArray()) {
                replacement.append('§').append(c);
            }
            matcher.appendReplacement(buffer, replacement.toString());
        }
        matcher.appendTail(buffer);
        return LegacyComponentSerializer.legacySection().deserialize(buffer.toString().replace('&', '§'));
    }
}
