package pl.sula008.pCore;

import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.ComponentBuilder;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Set;

public class ChatManager implements Listener {
    private final pCore core;
    private final DateTimeFormatter tf = DateTimeFormatter.ofPattern("HH:mm");

    public ChatManager(pCore core) {
        this.core = core;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChat(AsyncPlayerChatEvent e) {
        e.setCancelled(true);

        Player p = e.getPlayer();
        pCore.PlayerData d = core.getCache().get(p.getUniqueId());

        String time = LocalTime.now().format(tf);
        String level = (d != null) ? String.valueOf(d.lvl) : "1";
        String prefix = (d != null && d.prefix != null) ? d.prefix : "";

        // --- 1. WYBÓR FORMATU Z CONFIGU ---
        String rawFormat = "&7{PLAYER}: {MESSAGE}"; // Failsafe
        ConfigurationSection formats = core.getConfig().getConfigurationSection("settings.chat-formats");

        if (formats != null) {
            Set<String> keys = formats.getKeys(false);
            for (String key : keys) {
                String perm = formats.getString(key + ".permission");
                if (perm != null && (perm.equalsIgnoreCase("none") || p.hasPermission(perm))) {
                    String candidate = formats.getString(key + ".format");
                    if (candidate != null) {
                        rawFormat = candidate;
                    }
                    break; // Wybieramy pierwszy pasujący format od góry
                }
            }
        }

        // --- 2. SYSTEM WSPOMNIEŃ (MENTIONS) ---
        String rawMessage = e.getMessage();
        if (core.getConfig().getBoolean("settings.mentions.enabled") && p.hasPermission(core.getConfig().getString("settings.mentions.permission"))) {
            String mentionColor = core.getConfig().getString("settings.mentions.color", "&e");
            String soundName = core.getConfig().getString("settings.mentions.sound", "ENTITY_EXPERIENCE_ORB_PICKUP");

            for (Player online : Bukkit.getOnlinePlayers()) {
                if (rawMessage.contains(online.getName())) {
                    rawMessage = rawMessage.replace(online.getName(), color(mentionColor + online.getName() + "&r&f"));
                    online.playSound(online.getLocation(), Sound.valueOf(soundName), 1f, 1f);
                }
            }
        }

        String message = p.hasPermission("pcore.chat.colors") ? color(rawMessage) : rawMessage;

        // --- 3. BUDOWANIE WIADOMOŚCI ---
        String formatWithPrefix = applyPrefix(rawFormat, prefix);
        String formattedBase = color(formatWithPrefix
                .replace("{TIME}", time)
                .replace("{LEVEL}", level));

        String[] parts = formattedBase.split("\\{PLAYER\\}");
        if (parts.length == 0) return;

        String beforePlayer = parts[0];
        String afterPlayer = (parts.length > 1) ? parts[1].replace("{MESSAGE}", message) : ": " + message;

        // Dynamiczne wykrywanie koloru nicku
        String lastColor = ChatColor.getLastColors(beforePlayer);
        if (lastColor.isEmpty()) lastColor = ChatColor.GRAY.toString();

        TextComponent playerComp = new TextComponent(lastColor + p.getName());
        playerComp.setClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, p.getName() + " "));
        playerComp.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                new ComponentBuilder(color("&7Kliknij, aby wspomnieć &e" + p.getName())).create()));

        TextComponent finalMsg = new TextComponent(beforePlayer);
        finalMsg.addExtra(playerComp);
        finalMsg.addExtra(new TextComponent(afterPlayer));

        for (Player online : Bukkit.getOnlinePlayers()) {
            online.spigot().sendMessage(finalMsg);
        }
        Bukkit.getConsoleSender().sendMessage(beforePlayer + p.getName() + afterPlayer);
    }

    private String applyPrefix(String template, String pfx) {
        String coloredPfx = color(pfx);
        boolean hasPrefix = !ChatColor.stripColor(coloredPfx).trim().isEmpty();
        if (!hasPrefix) {
            return template
                    .replace("&8[{PREFIX}&8]", "")
                    .replace("[{PREFIX}]", "")
                    .replace("{PREFIX}", "")
                    .replace("%prefix%", "");
        }
        return template
                .replace("{PREFIX}", coloredPfx)
                .replace("%prefix%", coloredPfx);
    }

    private String color(String s) {
        return s == null ? "" : ChatColor.translateAlternateColorCodes('&', s);
    }
}