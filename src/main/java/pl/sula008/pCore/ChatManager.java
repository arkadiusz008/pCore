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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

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

        // 1. Wybor formatu z configu
        String rawFormat = "&7{PLAYER}: {MESSAGE}";
        ConfigurationSection formats = core.getConfig().getConfigurationSection("settings.chat-formats");
        if (formats != null) {
            Set<String> keys = formats.getKeys(false);
            for (String key : keys) {
                String perm = formats.getString(key + ".permission");
                if ("none".equalsIgnoreCase(perm) || (perm != null && p.hasPermission(perm))) {
                    String candidate = formats.getString(key + ".format");
                    if (candidate != null) {
                        rawFormat = candidate;
                    }
                    break;
                }
            }
        }

        // 2. Mentions (bezpieczne pobranie listy graczy i dzwieku)
        String rawMessage = e.getMessage();
        List<UUID> mentionedPlayers = new ArrayList<>();
        Sound mentionSound = null;

        boolean mentionsEnabled = core.getConfig().getBoolean("settings.mentions.enabled", false);
        String mentionPerm = core.getConfig().getString("settings.mentions.permission");

        if (mentionsEnabled && (mentionPerm == null || mentionPerm.isEmpty() || p.hasPermission(mentionPerm))) {
            String mentionColor = core.getConfig().getString("settings.mentions.color", "&e");
            String soundName = core.getConfig().getString("settings.mentions.sound", "ENTITY_EXPERIENCE_ORB_PICKUP");
            mentionSound = resolveSound(soundName);

            for (Player online : List.copyOf(Bukkit.getOnlinePlayers())) {
                String name = online.getName();
                if (!name.isEmpty() && rawMessage.contains(name)) {
                    rawMessage = rawMessage.replace(name, color(mentionColor + name + "&r"));
                    mentionedPlayers.add(online.getUniqueId());
                }
            }
        }

        String message = p.hasPermission("pcore.chat.colors") ? color(rawMessage) : rawMessage;

        // 3. Budowanie wiadomosci
        String formattedBase = color(rawFormat
                .replace("{TIME}", time)
                .replace("{LEVEL}", level)
                .replace("{PREFIX}", color(prefix)));

        int markerIdx = formattedBase.indexOf("{PLAYER}");
        if (markerIdx < 0) {
            return;
        }

        String beforePlayer = formattedBase.substring(0, markerIdx);
        String afterRaw = formattedBase.substring(markerIdx + "{PLAYER}".length());
        String afterPlayer = afterRaw.contains("{MESSAGE}")
                ? afterRaw.replace("{MESSAGE}", message)
                : afterRaw + ": " + message;

        String lastColor = ChatColor.getLastColors(beforePlayer);
        if (lastColor.isEmpty()) {
            lastColor = ChatColor.GRAY.toString();
        }

        TextComponent playerComp = new TextComponent(lastColor + p.getName());
        playerComp.setClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, p.getName() + " "));
        playerComp.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                new ComponentBuilder(color("&7Kliknij, aby wspomniec &e" + p.getName())).create()));

        TextComponent finalMsg = new TextComponent();
        for (var baseComp : TextComponent.fromLegacyText(beforePlayer)) {
            finalMsg.addExtra(baseComp);
        }
        finalMsg.addExtra(playerComp);
        for (var afterComp : TextComponent.fromLegacyText(afterPlayer)) {
            finalMsg.addExtra(afterComp);
        }

        String consoleLine = beforePlayer + p.getName() + afterPlayer;
        Sound finalSound = mentionSound;

        Bukkit.getScheduler().runTask(core, () -> {
            for (Player online : Bukkit.getOnlinePlayers()) {
                online.spigot().sendMessage(finalMsg);
            }
            if (finalSound != null) {
                for (UUID targetId : mentionedPlayers) {
                    Player target = Bukkit.getPlayer(targetId);
                    if (target != null && target.isOnline()) {
                        target.playSound(target.getLocation(), finalSound, 1.0f, 1.0f);
                    }
                }
            }
            Bukkit.getConsoleSender().sendMessage(consoleLine);
        });
    }

    private Sound resolveSound(String soundName) {
        if (soundName == null || soundName.isBlank()) {
            return null;
        }
        try {
            return Sound.valueOf(soundName.trim().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException ex) {
            core.getLogger().warning("Nieznany dzwiek w config.yml (settings.mentions.sound): " + soundName);
            return null;
        }
    }

    private String color(String s) {
        return s == null ? "" : ChatColor.translateAlternateColorCodes('&', s);
    }
}
