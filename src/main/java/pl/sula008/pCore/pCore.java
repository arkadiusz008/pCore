package pl.sula008.pCore;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.PluginCommand;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public class pCore extends JavaPlugin implements Listener {

    private static pCore instance;
    private Connection connection;
    private final Object dbLock = new Object();
    private static Economy econ = null;
    private final Map<UUID, PlayerData> cache = new ConcurrentHashMap<>();
    private LvlManager lvlManager;
    private PomocManager pomocManager;
    private TabManager tabManager;
    private ScoreboardManager scoreboardManager;

    @Override
    public void onEnable() {
        instance = this;

        if (!getDataFolder().exists() && !getDataFolder().mkdirs()) {
            getLogger().warning("Nie udalo sie utworzyc katalogu pluginu.");
        }
        saveDefaultConfig();
        saveResource("config-lvl.yml", false);
        saveResource("config-pomoc.yml", false);
        saveResource("config-tab.yml", false);
        saveResource("config-scoreboard.yml", false);

        if (!setupEconomy()) {
            getLogger().severe("Nie znaleziono Vault! Nagrody pieniezne nie beda wyplacane.");
        }

        initDatabase();

        this.lvlManager = new LvlManager(this);
        this.pomocManager = new PomocManager(this);
        this.tabManager = new TabManager(this);
        this.scoreboardManager = new ScoreboardManager(this);

        bindCommand("lvl", lvlManager, lvlManager);
        bindCommand("pcore", lvlManager, lvlManager);
        bindCommand("pomoc", pomocManager, null);
        bindCommand("sb", scoreboardManager, scoreboardManager);

        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(lvlManager, this);
        getServer().getPluginManager().registerEvents(pomocManager, this);
        getServer().getPluginManager().registerEvents(scoreboardManager, this);
        getServer().getPluginManager().registerEvents(new ChatManager(this), this);
        getServer().getPluginManager().registerEvents(new RatatajHandler(this), this);

        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            new pCoreExpansion(this).register();
            getLogger().info("Zarejestrowano pCoreExpansion w PlaceholderAPI!");
        }

        Bukkit.getScheduler().runTaskTimerAsynchronously(this, () -> {
            for (UUID u : cache.keySet()) {
                lvlManager.savePlayerData(u, false);
            }
        }, 6000L, 6000L);
    }

    private void bindCommand(String name, CommandExecutor executor, TabCompleter tabCompleter) {
        PluginCommand cmd = getCommand(name);
        if (cmd == null) {
            getLogger().severe("Brak komendy '" + name + "' w plugin.yml!");
            return;
        }
        cmd.setExecutor(executor);
        if (tabCompleter != null) {
            cmd.setTabCompleter(tabCompleter);
        }
    }

    @Override
    public void onDisable() {
        if (scoreboardManager != null) {
            scoreboardManager.shutdown();
        }
        if (tabManager != null) {
            tabManager.shutdown();
        }
        if (lvlManager != null) {
            for (UUID u : new ArrayList<>(cache.keySet())) {
                lvlManager.savePlayerData(u, true, false);
            }
        }
        synchronized (dbLock) {
            try {
                if (connection != null && !connection.isClosed()) {
                    connection.close();
                }
            } catch (SQLException e) {
                getLogger().warning("Blad zamykania bazy SQLite: " + e.getMessage());
            }
        }
    }

    private void initDatabase() {
        synchronized (dbLock) {
            try {
                connection = DriverManager.getConnection("jdbc:sqlite:" + getDataFolder() + "/database.db");
                try (Statement s = connection.createStatement()) {
                    s.execute("CREATE TABLE IF NOT EXISTS players (uuid TEXT PRIMARY KEY, xp REAL, lvl INTEGER, exto REAL, female INTEGER, prefix TEXT DEFAULT '')");
                    s.execute("CREATE TABLE IF NOT EXISTS placed_blocks (location TEXT PRIMARY KEY)");
                    s.execute("CREATE TABLE IF NOT EXISTS storage (uuid TEXT, material TEXT, amount INTEGER, data TEXT DEFAULT '')");
                    s.execute("CREATE TABLE IF NOT EXISTS scoreboard_settings (uuid TEXT PRIMARY KEY, sb_enabled INTEGER)");
                    try {
                        s.execute("ALTER TABLE storage ADD COLUMN data TEXT DEFAULT ''");
                    } catch (SQLException ignored) {
                        // Kolumna data juz istnieje w bazie
                    }
                }
            } catch (SQLException e) {
                getLogger().severe("Blad inicjalizacji bazy SQLite: " + e.getMessage());
            }
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        UUID u = p.getUniqueId();

        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            PlayerData data;
            synchronized (dbLock) {
                if (connection == null) {
                    return;
                }
                try (PreparedStatement ps = connection.prepareStatement("SELECT * FROM players WHERE uuid = ?")) {
                    ps.setString(1, u.toString());
                    try (ResultSet rs = ps.executeQuery()) {
                        if (rs.next()) {
                            data = new PlayerData(
                                    rs.getDouble("xp"),
                                    rs.getInt("lvl"),
                                    rs.getDouble("exto"),
                                    rs.getInt("female") == 1
                            );
                            data.prefix = rs.getString("prefix");
                        } else {
                            data = new PlayerData(0.0, 1, 100.0, false);
                        }
                    }
                } catch (SQLException ex) {
                    getLogger().warning("Blad odczytu gracza " + u + ": " + ex.getMessage());
                    return;
                }
            }

            cache.put(u, data);
            if (scoreboardManager != null) {
                scoreboardManager.loadPlayerState(u);
            }
            Bukkit.getScheduler().runTask(this, () -> {
                if (p.isOnline()) {
                    updateTab(p, data);
                    if (scoreboardManager != null) {
                        scoreboardManager.applyScoreboard(p, data);
                    }
                }
            });
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        if (lvlManager != null) {
            lvlManager.savePlayerData(e.getPlayer().getUniqueId(), true);
        }
    }

    public void updateTab(Player p, PlayerData data) {
        if (tabManager != null) {
            tabManager.applyTab(p, data);
            return;
        }

        FileConfiguration cfg = (lvlManager != null && lvlManager.getLvlConfig() != null)
                ? lvlManager.getLvlConfig()
                : getConfig();

        String rawFormat = "&7[&a{LEVEL}&7] &f{PLAYER}";
        ConfigurationSection formats = cfg.getConfigurationSection("settings.tab-formats");

        if (formats != null) {
            for (String key : formats.getKeys(false)) {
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

        String pfx = (data != null && data.prefix != null) ? data.prefix : "";
        int lvl = (data != null) ? data.lvl : 1;

        String formatWithPrefix = applyPrefix(rawFormat, pfx);

        p.setPlayerListName(ChatColor.translateAlternateColorCodes('&', formatWithPrefix
                .replace("{LEVEL}", String.valueOf(lvl))
                .replace("%lvl%", String.valueOf(lvl))
                .replace("{PLAYER}", p.getName())
                .replace("%player%", p.getName())));
    }

    private String applyPrefix(String template, String pfx) {
        String coloredPfx = (pfx == null) ? "" : ChatColor.translateAlternateColorCodes('&', pfx);
        boolean hasPrefix = !ChatColor.stripColor(coloredPfx).trim().isEmpty();
        if (!hasPrefix) {
            return template
                    .replace("&8[{PREFIX}&8]", "")
                    .replace("[{PREFIX}]", "")
                    .replace("{PREFIX}", "")
                    .replace("%prefix%", "");
        }
        return template
                .replace("{PREFIX}", pfx)
                .replace("%prefix%", pfx);
    }

    private boolean setupEconomy() {
        if (getServer().getPluginManager().getPlugin("Vault") == null) {
            return false;
        }
        RegisteredServiceProvider<Economy> rsp = getServer().getServicesManager().getRegistration(Economy.class);
        if (rsp == null) {
            return false;
        }
        econ = rsp.getProvider();
        return econ != null;
    }

    public static pCore getInstance() { return instance; }
    public Connection getSql() { return connection; }
    public Object getDbLock() { return dbLock; }
    public Economy getEcon() { return econ; }
    public Map<UUID, PlayerData> getCache() { return cache; }
    public LvlManager getLvlManager() { return lvlManager; }
    public PomocManager getPomocManager() { return pomocManager; }
    public TabManager getTabManager() { return tabManager; }
    public ScoreboardManager getScoreboardManager() { return scoreboardManager; }

    public static class PlayerData {
        public double xp, exto;
        public int lvl;
        public boolean isFemale;
        public String prefix = "";

        public PlayerData(double x, int l, double e, boolean f) {
            this.xp = x;
            this.lvl = l;
            this.exto = e;
            this.isFemale = f;
        }
    }

    @Override
    public void reloadConfig() {
        super.reloadConfig();
        if (lvlManager != null) {
            lvlManager.loadPluginData();
        }
        if (tabManager != null) {
            tabManager.reload();
        } else {
            for (Player p : Bukkit.getOnlinePlayers()) {
                PlayerData d = cache.get(p.getUniqueId());
                if (d != null) {
                    updateTab(p, d);
                }
            }
        }
        if (scoreboardManager != null) {
            scoreboardManager.reload();
        }
        if (pomocManager != null) {
            pomocManager.reload();
        }
    }
}
