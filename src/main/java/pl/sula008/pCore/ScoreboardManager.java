package pl.sula008.pCore;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Score;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.scoreboard.Team;

import java.io.File;
import java.lang.reflect.Method;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class ScoreboardManager implements CommandExecutor, TabCompleter, Listener {

    private static final String OBJECTIVE_NAME = "pcore_sb";
    private static final String[] ENTRY_KEYS = {
            "§0", "§1", "§2", "§3", "§4", "§5", "§6", "§7",
            "§8", "§9", "§a", "§b", "§c", "§d", "§e", "§f"
    };

    private final pCore core;
    private File configFile;
    private FileConfiguration config;

    private boolean defaultEnabled = true;
    private long refreshTicks = 40L;
    private int centerWidth = 110;
    private String title = "&6&lpCore";
    private List<String> lines = List.of();
    private boolean numberFormatWarned = false;

    private final Map<UUID, Boolean> playerStates = new ConcurrentHashMap<>();
    private final Map<UUID, Scoreboard> playerBoards = new ConcurrentHashMap<>();
    private BukkitTask refreshTask;

    public ScoreboardManager(pCore core) {
        this.core = core;
        reload();
    }

    public void reload() {
        configFile = new File(core.getDataFolder(), "config-scoreboard.yml");
        if (!configFile.exists()) {
            core.saveResource("config-scoreboard.yml", false);
        }
        config = YamlConfiguration.loadConfiguration(configFile);

        defaultEnabled = config.getBoolean("settings.default-enabled", true);
        refreshTicks = Math.max(20L, config.getLong("settings.refresh-ticks", 40L));
        centerWidth = Math.max(40, Math.min(240, config.getInt("settings.center-width", 110)));
        title = config.getString("settings.title", "&6&lpCore");
        lines = config.getStringList("settings.lines");
        numberFormatWarned = false;

        restartRefreshTask();
        refreshAllOnline();
    }

    private void restartRefreshTask() {
        if (refreshTask != null) {
            refreshTask.cancel();
            refreshTask = null;
        }
        if (core.isEnabled()) {
            refreshTask = Bukkit.getScheduler().runTaskTimer(core, this::refreshAllOnline, refreshTicks, refreshTicks);
        }
    }

    public void shutdown() {
        if (refreshTask != null) {
            refreshTask.cancel();
            refreshTask = null;
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            removeScoreboard(p);
        }
        playerBoards.clear();
    }

    public boolean isEnabled(UUID uuid) {
        return playerStates.getOrDefault(uuid, defaultEnabled);
    }

    public void loadPlayerState(UUID uuid) {
        Bukkit.getScheduler().runTaskAsynchronously(core, () -> {
            boolean enabled = defaultEnabled;
            synchronized (core.getDbLock()) {
                if (core.getSql() != null) {
                    try (PreparedStatement ps = core.getSql().prepareStatement(
                            "SELECT sb_enabled FROM scoreboard_settings WHERE uuid = ?"
                    )) {
                        ps.setString(1, uuid.toString());
                        try (ResultSet rs = ps.executeQuery()) {
                            if (rs.next()) {
                                enabled = rs.getInt("sb_enabled") == 1;
                            }
                        }
                    } catch (SQLException ex) {
                        core.getLogger().warning("Blad odczytu stanu Scoreboard dla " + uuid + ": " + ex.getMessage());
                    }
                }
            }

            playerStates.put(uuid, enabled);
            Bukkit.getScheduler().runTask(core, () -> {
                Player p = Bukkit.getPlayer(uuid);
                if (p != null && p.isOnline()) {
                    applyScoreboard(p, core.getCache().get(uuid));
                }
            });
        });
    }

    public void setEnabled(Player player, boolean enabled, boolean saveAsync) {
        UUID uuid = player.getUniqueId();
        playerStates.put(uuid, enabled);
        applyScoreboard(player, core.getCache().get(uuid));

        if (saveAsync) {
            Bukkit.getScheduler().runTaskAsynchronously(core, () -> savePlayerStateSync(uuid, enabled));
        } else {
            savePlayerStateSync(uuid, enabled);
        }
    }

    private void savePlayerStateSync(UUID uuid, boolean enabled) {
        synchronized (core.getDbLock()) {
            if (core.getSql() == null) return;
            try (PreparedStatement ps = core.getSql().prepareStatement(
                    "INSERT INTO scoreboard_settings (uuid, sb_enabled) VALUES (?, ?) " +
                            "ON CONFLICT(uuid) DO UPDATE SET sb_enabled = excluded.sb_enabled"
            )) {
                ps.setString(1, uuid.toString());
                ps.setInt(2, enabled ? 1 : 0);
                ps.executeUpdate();
            } catch (SQLException ex) {
                core.getLogger().warning("Blad zapisu stanu Scoreboard dla " + uuid + ": " + ex.getMessage());
            }
        }
    }

    public void applyScoreboard(Player p, pCore.PlayerData data) {
        if (p == null || !p.isOnline()) return;

        if (!isEnabled(p.getUniqueId())) {
            removeScoreboard(p);
            return;
        }

        org.bukkit.scoreboard.ScoreboardManager bukkitSb = Bukkit.getScoreboardManager();
        if (bukkitSb == null) return;

        Scoreboard board = playerBoards.computeIfAbsent(p.getUniqueId(), id -> bukkitSb.getNewScoreboard());
        Objective obj = board.getObjective(OBJECTIVE_NAME);
        if (obj == null) {
            obj = board.registerNewObjective(OBJECTIVE_NAME, Criteria.DUMMY, "pCore");
            obj.setDisplaySlot(DisplaySlot.SIDEBAR);
        }
        hideScoreNumbers(obj);

        int lvl = (data != null) ? data.lvl : 1;
        double xp = (data != null) ? data.xp : 0.0;
        String pfx = (data != null && data.prefix != null) ? data.prefix : "";

        String rawTitle = applyPlaceholders(p, title, lvl, xp, pfx);
        CenterResult titleCenter = stripCenterTag(rawTitle);
        String coloredTitle = color(titleCenter.text());
        if (titleCenter.centered()) {
            coloredTitle = centerLine(coloredTitle, centerWidth);
        }
        obj.setDisplayName(truncate(coloredTitle, 128));

        List<String> rawLines = (lines != null) ? lines : List.of();
        int count = Math.min(rawLines.size(), ENTRY_KEYS.length);

        for (int i = count; i < ENTRY_KEYS.length; i++) {
            String entry = ENTRY_KEYS[i];
            board.resetScores(entry);
            Team old = board.getTeam("sb_" + i);
            if (old != null) old.unregister();
        }

        for (int i = 0; i < count; i++) {
            String entry = ENTRY_KEYS[i];
            String teamName = "sb_" + i;
            Team team = board.getTeam(teamName);
            if (team == null) {
                team = board.registerNewTeam(teamName);
                if (!team.hasEntry(entry)) {
                    team.addEntry(entry);
                }
            }

            String rawLine = applyPlaceholders(p, rawLines.get(i), lvl, xp, pfx);
            CenterResult lineCenter = stripCenterTag(rawLine);
            String text = color(lineCenter.text());
            if (lineCenter.centered()) {
                text = centerLine(text, centerWidth);
            }

            String[] split = splitForTeam(text);
            team.setPrefix(split[0]);
            team.setSuffix(split[1]);

            Score score = obj.getScore(entry);
            score.setScore(count - i);
            hideScoreNumbers(score);
        }

        if (p.getScoreboard() != board) {
            p.setScoreboard(board);
        }
    }

    private record CenterResult(boolean centered, String text) {}

    private CenterResult stripCenterTag(String input) {
        if (input == null) return new CenterResult(false, "");
        String trimmed = input.stripLeading();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("%center%")) {
            return new CenterResult(true, trimmed.substring("%center%".length()).stripLeading());
        }
        if (lower.startsWith("{center}")) {
            return new CenterResult(true, trimmed.substring("{center}".length()).stripLeading());
        }
        return new CenterResult(false, input);
    }

    private String centerLine(String coloredText, int targetWidth) {
        if (coloredText == null || coloredText.isEmpty()) {
            return "";
        }
        String plain = ChatColor.stripColor(coloredText);
        int plainWidth = approxWidth(plain);
        if (plainWidth >= targetWidth) {
            return coloredText;
        }
        int spaceWidth = approxWidth(" ");
        int spaces = Math.max(0, (targetWidth - plainWidth) / 2 / spaceWidth);
        return " ".repeat(spaces) + coloredText;
    }

    private int approxWidth(String s) {
        int width = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            width += switch (c) {
                case 'i', 'l', '!', '.', ',', ':', ';', '|', '\'' -> 2;
                case ' ' -> 4;
                case 'I', 't', '[', ']', '`', '"' -> 4;
                case 'f', 'k', '(', ')', '{', '}' -> 5;
                default -> 6;
            };
        }
        return width;
    }

    private void hideScoreNumbers(Object target) {
        if (target == null) return;
        try {
            Class<?> numberFormatClass = Class.forName("io.papermc.paper.scoreboard.numbers.NumberFormat");
            Object blank = numberFormatClass.getMethod("blank").invoke(null);

            Method method = findNumberFormatMethod(target.getClass(), numberFormatClass);
            if (method == null) {
                throw new NoSuchMethodException("Brak metody numberFormat na " + target.getClass().getName());
            }
            method.setAccessible(true);
            method.invoke(target, blank);
        } catch (ReflectiveOperationException | SecurityException ex) {
            if (!numberFormatWarned) {
                numberFormatWarned = true;
                core.getLogger().warning("Nie udalo sie ukryc numerow scoreboarda (NumberFormat): " + ex.getMessage());
            }
        }
    }

    private Method findNumberFormatMethod(Class<?> type, Class<?> paramType) {
        for (Class<?> iface : type.getInterfaces()) {
            try {
                return iface.getMethod("numberFormat", paramType);
            } catch (NoSuchMethodException ignored) {
            }
            Method nested = findNumberFormatMethod(iface, paramType);
            if (nested != null) return nested;
        }
        Class<?> superClass = type.getSuperclass();
        if (superClass != null) {
            Method fromSuper = findNumberFormatMethod(superClass, paramType);
            if (fromSuper != null) return fromSuper;
        }
        try {
            return type.getDeclaredMethod("numberFormat", paramType);
        } catch (NoSuchMethodException ignored) {
            return null;
        }
    }

    public void removeScoreboard(Player p) {
        if (p == null) return;
        playerBoards.remove(p.getUniqueId());
        org.bukkit.scoreboard.ScoreboardManager bukkitSb = Bukkit.getScoreboardManager();
        if (bukkitSb != null && p.isOnline()) {
            p.setScoreboard(bukkitSb.getMainScoreboard());
        }
    }

    public void refreshAllOnline() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            applyScoreboard(p, core.getCache().get(p.getUniqueId()));
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent e) {
        UUID uuid = e.getPlayer().getUniqueId();
        playerStates.remove(uuid);
        playerBoards.remove(uuid);
    }

    private String[] splitForTeam(String text) {
        if (text == null || text.isEmpty()) {
            return new String[]{"", ""};
        }
        if (text.length() <= 64) {
            return new String[]{text, ""};
        }
        String prefix = text.substring(0, 64);
        String lastColors = ChatColor.getLastColors(prefix);
        String suffix = truncate(lastColors + text.substring(64), 64);
        return new String[]{prefix, suffix};
    }

    private String truncate(String s, int max) {
        return (s.length() <= max) ? s : s.substring(0, max);
    }

    private String applyPlaceholders(Player p, String template, int lvl, double xp, String pfx) {
        String out = replacePlaceholders(template, p, lvl, xp, pfx);
        if (out.isEmpty() || p == null) return out;

        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            try {
                Class<?> papiClass = Class.forName("me.clip.placeholderapi.PlaceholderAPI");
                Method setPlaceholders = papiClass.getMethod("setPlaceholders", Player.class, String.class);
                Object result = setPlaceholders.invoke(null, p, out);
                if (result instanceof String s) {
                    out = s;
                }
            } catch (ReflectiveOperationException ex) {
                core.getLogger().fine("Blad PlaceholderAPI dla scoreboarda " + p.getName() + ": " + ex.getMessage());
            }
        }
        return out;
    }

    private String replacePlaceholders(String template, Player p, int lvl, double xp, String pfx) {
        if (template == null) return "";
        String money = "0";
        if (core.getEcon() != null) {
            money = String.format(Locale.US, "%.0f", core.getEcon().getBalance(p));
        }
        return template
                .replace("{LEVEL}", String.valueOf(lvl))
                .replace("%lvl%", String.valueOf(lvl))
                .replace("{XP}", String.format(Locale.US, "%.1f", xp))
                .replace("{PING}", String.valueOf(Math.max(0, p.getPing())))
                .replace("{PLAYER}", p.getName())
                .replace("%player%", p.getName())
                .replace("{PREFIX}", pfx != null ? pfx : "")
                .replace("%prefix%", pfx != null ? pfx : "")
                .replace("{MONEY}", money)
                .replace("{ONLINE}", String.valueOf(Bukkit.getOnlinePlayers().size()))
                .replace("{MAX}", String.valueOf(Bukkit.getMaxPlayers()));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(color(msg("messages.only-player", "&cKomenda tylko dla graczy.")));
            return true;
        }

        String prefix = getPrefix();
        if (args.length == 0) {
            player.sendMessage(color(msg("messages.usage", "%prefix%&eUzycie: &f/sb <on|off|status>")
                    .replace("%prefix%", prefix)));
            return true;
        }

        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "on" -> {
                setEnabled(player, true, true);
                player.sendMessage(color(msg("messages.enabled", "%prefix%&aWlaczono scoreboard.")
                        .replace("%prefix%", prefix)));
            }
            case "off" -> {
                setEnabled(player, false, true);
                player.sendMessage(color(msg("messages.disabled", "%prefix%&cWylaczono scoreboard.")
                        .replace("%prefix%", prefix)));
            }
            case "status" -> {
                String state = isEnabled(player.getUniqueId()) ? "&aWLACZONY" : "&cWYLACZONY";
                player.sendMessage(color(msg("messages.status", "%prefix%&7Scoreboard: %state%")
                        .replace("%prefix%", prefix)
                        .replace("%state%", state)));
            }
            default -> player.sendMessage(color(msg("messages.usage", "%prefix%&eUzycie: &f/sb <on|off|status>")
                    .replace("%prefix%", prefix)));
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            String q = args[0].toLowerCase(Locale.ROOT);
            List<String> out = new ArrayList<>();
            for (String opt : List.of("on", "off", "status")) {
                if (opt.startsWith(q)) out.add(opt);
            }
            return out;
        }
        return List.of();
    }

    private String getPrefix() {
        if (core.getLvlManager() != null && core.getLvlManager().getLvlConfig() != null) {
            return core.getLvlManager().getLvlConfig().getString("settings.prefix", "&7[&6pCore&7] ");
        }
        return "&7[&6pCore&7] ";
    }

    private String msg(String path, String fallback) {
        return config != null ? config.getString(path, fallback) : fallback;
    }

    private String color(String s) {
        return s == null ? "" : ChatColor.translateAlternateColorCodes('&', s);
    }
}
