package pl.sula008.pCore;

import net.milkbowl.vault.economy.Economy;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.RegisteredServiceProvider;
import org.bukkit.plugin.java.JavaPlugin;
import java.sql.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class pCore extends JavaPlugin implements Listener {

    private static pCore instance;
    private Connection connection;
    private static Economy econ = null;
    private final Map<UUID, PlayerData> cache = new ConcurrentHashMap<>();
    private LvlManager lvlManager;

    @Override
    public void onEnable() {
        instance = this;

        if (!getDataFolder().exists()) getDataFolder().mkdirs();
        saveDefaultConfig();
        saveResource("config-lvl.yml", false);
        // DODANO:
        saveResource("config-pomoc.yml", false);

        if (!setupEconomy()) {
            getLogger().severe("Nie znaleziono Vault! Nagrody pieniezne nie beda wyplacane.");
        }

        initDatabase();

        this.lvlManager = new LvlManager(this);

        getCommand("lvl").setExecutor(lvlManager);
        getCommand("lvl").setTabCompleter(lvlManager);
        getCommand("pcore").setExecutor(lvlManager);
        getCommand("pcore").setTabCompleter(lvlManager);
        // DODANO:
        getCommand("pomoc").setExecutor(lvlManager);


        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(lvlManager, this);
        getServer().getPluginManager().registerEvents(new ChatManager(this), this);
        getServer().getPluginManager().registerEvents(new RatatajHandler(this), this);
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            new pCoreExpansion(this).register();
            getLogger().info("Zarejestrowano pCoreExpansion w PlaceholderAPI!");
        }

        Bukkit.getScheduler().runTaskTimerAsynchronously(this, () -> {
            for (UUID u : cache.keySet()) lvlManager.savePlayerData(u, false);
        }, 6000L, 6000L);
    }

    @Override
    public void onDisable() {
        if (lvlManager != null) {
            for (UUID u : cache.keySet()) {
                lvlManager.savePlayerData(u, true);
            }
        }
        try {
            if (connection != null && !connection.isClosed()) connection.close();
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }

    private void initDatabase() {
        try {
            connection = DriverManager.getConnection("jdbc:sqlite:" + getDataFolder() + "/database.db");
            Statement s = connection.createStatement();
            s.execute("CREATE TABLE IF NOT EXISTS players (uuid TEXT PRIMARY KEY, xp REAL, lvl INTEGER, exto REAL, female INTEGER, prefix TEXT DEFAULT '')");
            s.execute("CREATE TABLE IF NOT EXISTS placed_blocks (location TEXT PRIMARY KEY)");
            s.execute("CREATE TABLE IF NOT EXISTS storage (uuid TEXT, material TEXT, amount INTEGER)");
        } catch (SQLException e) {
            e.printStackTrace();
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        UUID u = p.getUniqueId();

        Bukkit.getScheduler().runTaskAsynchronously(this, () -> {
            try (PreparedStatement ps = connection.prepareStatement("SELECT * FROM players WHERE uuid = ?")) {
                ps.setString(1, u.toString());
                ResultSet rs = ps.executeQuery();
                PlayerData data;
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
                cache.put(u, data);

                Bukkit.getScheduler().runTask(this, () -> updateTab(p, data));

            } catch (SQLException ex) {
                ex.printStackTrace();
            }
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        lvlManager.savePlayerData(e.getPlayer().getUniqueId(), true);
    }

    public void updateTab(Player p, PlayerData data) {
        String format = getConfig().getString("settings.tab-format", "&7[&a%lvl%&7] &f%player%");
        p.setPlayerListName(ChatColor.translateAlternateColorCodes('&', format
                .replace("%lvl%", String.valueOf(data.lvl))
                .replace("%player%", p.getName())));
    }

    private boolean setupEconomy() {
        if (getServer().getPluginManager().getPlugin("Vault") == null) return false;
        RegisteredServiceProvider<Economy> rsp = getServer().getServicesManager().getRegistration(Economy.class);
        if (rsp == null) return false;
        econ = rsp.getProvider();
        return econ != null;
    }

    public static pCore getInstance() { return instance; }
    public Connection getSql() { return connection; }
    public Economy getEcon() { return econ; }
    public Map<UUID, PlayerData> getCache() { return cache; }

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
            for (Player p : Bukkit.getOnlinePlayers()) {
                PlayerData d = cache.get(p.getUniqueId());
                if (d != null) updateTab(p, d);
            }
        }
    }
}