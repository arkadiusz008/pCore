package pl.sula008.pCore;

import me.clip.placeholderapi.PlaceholderAPI;
import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.ClickEvent;
import net.md_5.bungee.api.chat.ComponentBuilder;
import net.md_5.bungee.api.chat.HoverEvent;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.*;
import org.bukkit.block.data.Ageable;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Firework;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.EnchantmentStorageMeta;
import org.bukkit.inventory.meta.FireworkMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.io.BukkitObjectInputStream;
import org.bukkit.util.io.BukkitObjectOutputStream;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.*;
import java.util.stream.Collectors;

public class LvlManager implements Listener, CommandExecutor, TabCompleter {

    private final pCore core;
    private final List<LevelMultiplierRange> levelMultipliers = new ArrayList<>();
    private final Map<Material, Double> baseXP = new HashMap<>();
    private final Map<EntityType, Double> mobXP = new HashMap<>();
    private final Map<Material, Double> woodXP = new HashMap<>();
    private final Map<Material, Double> cropXP = new HashMap<>();
    private final Map<Material, Double> fishingXP = new HashMap<>();
    private boolean fishingEnabled = true;
    private double fishingDefaultXP = 0.0;
    private final Set<String> placedBlocks = Collections.synchronizedSet(new HashSet<>());
    private final Map<Integer, RewardData> levelRewards = new TreeMap<>();
    private final Map<Integer, BonusEffect> allBonusEffects = new HashMap<>();
    private final Map<Integer, PrefixReward> allPrefixes = new HashMap<>();
    private final NamespacedKey ratatajKey;
    private String prefix;
    private FileConfiguration lvlConfig;
    private File lvlConfigFile;
    private FileConfiguration pomocConfig;
    private File pomocConfigFile;

    public LvlManager(pCore core) {
        this.core = core;
        createLvlConfig();
        this.ratatajKey = new NamespacedKey(core, "ratataj_item");
        createPomocConfig();
        loadPluginData();
        loadPlacedBlocks();
    }

    public FileConfiguration getLvlConfig() {
        return lvlConfig;
    }

    private void createLvlConfig() {
        lvlConfigFile = new File(core.getDataFolder(), "config-lvl.yml");
        if (!lvlConfigFile.exists()) {
            core.saveResource("config-lvl.yml", false);
        }
        lvlConfig = YamlConfiguration.loadConfiguration(lvlConfigFile);
    }

    private void createPomocConfig() {
        pomocConfigFile = new File(core.getDataFolder(), "config-pomoc.yml");
        if (!pomocConfigFile.exists()) {
            core.saveResource("config-pomoc.yml", false);
        }
        pomocConfig = YamlConfiguration.loadConfiguration(pomocConfigFile);
    }

    private void loadPlacedBlocks() {
        synchronized (core.getDbLock()) {
            Connection conn = core.getSql();
            if (conn == null) return;
            try (Statement s = conn.createStatement();
                 ResultSet rs = s.executeQuery("SELECT location FROM placed_blocks")) {
                while (rs.next()) {
                    placedBlocks.add(rs.getString("location"));
                }
            } catch (SQLException e) {
                core.getLogger().warning("Blad ladowania placed_blocks: " + e.getMessage());
            }
        }
    }

    public void loadPluginData() {
        lvlConfig = YamlConfiguration.loadConfiguration(lvlConfigFile);
        pomocConfig = YamlConfiguration.loadConfiguration(pomocConfigFile);

        prefix = ChatColor.translateAlternateColorCodes('&', lvlConfig.getString("settings.prefix", "&7[&6pCore&7] "));
        levelRewards.clear();
        allBonusEffects.clear();
        allPrefixes.clear();
        baseXP.clear();
        mobXP.clear();
        woodXP.clear();
        cropXP.clear();
        fishingXP.clear();

        levelMultipliers.clear();
        ConfigurationSection multSec = lvlConfig.getConfigurationSection("settings.level-xp-multipliers");
        if (multSec != null) {
            for (String rangeKey : multSec.getKeys(false)) {
                try {
                    String[] parts = rangeKey.trim().split("-");
                    int min = Integer.parseInt(parts[0].trim());
                    int max = (parts.length > 1) ? Integer.parseInt(parts[1].trim()) : min;
                    double mult = multSec.getDouble(rangeKey, 1.0);
                    levelMultipliers.add(new LevelMultiplierRange(min, max, mult));
                } catch (Exception e) {
                    core.getLogger().warning("Blad przedzialu XP w level-xp-multipliers: " + rangeKey);
                }
            }
            levelMultipliers.sort(Comparator.comparingInt(r -> r.min));
        }

        ConfigurationSection rewardsSec = lvlConfig.getConfigurationSection("rewards");
        if (rewardsSec != null) {
            for (String key : rewardsSec.getKeys(false)) {
                try {
                    int lvl = Integer.parseInt(key);
                    ConfigurationSection s = rewardsSec.getConfigurationSection(key);
                    if (s == null) continue;

                    List<ItemStack> items = new ArrayList<>();
                    for (String ri : s.getStringList("items")) {
                        if (ri == null || ri.equalsIgnoreCase("none") || ri.trim().isEmpty()) continue;
                        items.add(parseItemReward(ri));
                    }

                    List<BonusEffect> effects = new ArrayList<>();
                    for (String re : s.getStringList("effects")) {
                        if (re == null || re.equalsIgnoreCase("none") || re.isEmpty()) continue;
                        String[] p = re.split(";", 5);
                        String perm = p.length > 4 ? p[4].trim() : null;
                        PotionEffectType effectType = PotionEffectType.getByName(p[0].trim().toUpperCase(Locale.ROOT));
                        if (effectType == null) {
                            core.getLogger().warning("Nieznany efekt w config-lvl.yml: " + p[0]);
                            continue;
                        }
                        BonusEffect be = new BonusEffect(
                                effectType,
                                Integer.parseInt(p[1].trim()),
                                Integer.parseInt(p[2].trim()),
                                ChatColor.translateAlternateColorCodes('&', p[3]),
                                lvl,
                                perm
                        );
                        effects.add(be);
                        allBonusEffects.put(be.slot, be);
                    }

                    PrefixReward pr = null;
                    String rawPrefix = s.getString("prefix");
                    if (rawPrefix != null && !rawPrefix.equalsIgnoreCase("none") && !rawPrefix.trim().isEmpty()) {
                        String[] p = rawPrefix.split(";", 3);
                        int slot = Integer.parseInt(p[0].trim());
                        String pfxText = p.length > 1 ? p[1] : "";
                        String perm = p.length > 2 ? p[2].trim() : null;
                        pr = new PrefixReward(slot, pfxText, lvl, perm);
                        allPrefixes.put(pr.slot, pr);
                    }

                    levelRewards.put(lvl, new RewardData(
                            ChatColor.translateAlternateColorCodes('&', s.getString("name", "")),
                            items,
                            s.getDouble("money"),
                            effects,
                            pr
                    ));
                } catch (Exception e) {
                    core.getLogger().warning("Blad poziomu: " + key);
                }
            }
        }

        loadMaterialMap("ores", baseXP, "Blad rudy: ");
        loadEntityMap("mobs", mobXP, "Blad moba: ");
        loadMaterialMap("wood", woodXP, "Blad drewna: ");
        loadMaterialMap("crops", cropXP, "Blad rosliny: ");

        fishingEnabled = lvlConfig.getBoolean("fishing.enabled", false);
        fishingDefaultXP = lvlConfig.getDouble("fishing.default-xp", 0.0);
        loadMaterialMap("fishing.items", fishingXP, "Blad ryby/lowienia: ");
    }

    private void loadMaterialMap(String path, Map<Material, Double> target, String errPrefix) {
        ConfigurationSection sec = lvlConfig.getConfigurationSection(path);
        if (sec == null) return;
        for (String key : sec.getKeys(false)) {
            try {
                target.put(Material.valueOf(key.toUpperCase(Locale.ROOT)), sec.getDouble(key));
            } catch (Exception e) {
                core.getLogger().warning(errPrefix + key);
            }
        }
    }

    private void loadEntityMap(String path, Map<EntityType, Double> target, String errPrefix) {
        ConfigurationSection sec = lvlConfig.getConfigurationSection(path);
        if (sec == null) return;
        for (String key : sec.getKeys(false)) {
            try {
                target.put(EntityType.valueOf(key.toUpperCase(Locale.ROOT)), sec.getDouble(key));
            } catch (Exception e) {
                core.getLogger().warning(errPrefix + key);
            }
        }
    }

    private ItemStack parseItemReward(String raw) {
        String[] parts = raw.split("\\|");
        String[] base = parts[0].trim().split(";");

        Material mat = Material.valueOf(base[0].trim().toUpperCase(Locale.ROOT));
        int amount = (base.length > 1) ? Integer.parseInt(base[1].trim()) : 1;

        ItemStack item = new ItemStack(mat, amount);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;

        for (int i = 1; i < parts.length; i++) {
            String token = parts[i].trim();
            if (token.isEmpty()) continue;

            int colon = token.indexOf(':');
            if (colon <= 0) continue;

            String key = token.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String value = token.substring(colon + 1).trim();

            switch (key) {
                case "name" -> meta.setDisplayName(color(value));
                case "lore" -> {
                    List<String> loreLines = new ArrayList<>();
                    for (String line : value.split("\\\\n")) {
                        loreLines.add(color(line));
                    }
                    meta.setLore(loreLines);
                }
                case "unbreakable" -> meta.setUnbreakable(Boolean.parseBoolean(value));
                case "ench", "enchant", "enchants" -> {
                    for (String enchEntry : value.split(",")) {
                        String trimmed = enchEntry.trim();
                        if (trimmed.isEmpty()) continue;
                        String[] ep = trimmed.split(":");
                        Enchantment ench = resolveEnchantment(ep[0].trim());
                        int level = (ep.length > 1) ? Integer.parseInt(ep[1].trim()) : 1;
                        if (ench != null) {
                            if (meta instanceof EnchantmentStorageMeta storageMeta) {
                                storageMeta.addStoredEnchant(ench, level, true);
                            } else {
                                meta.addEnchant(ench, level, true);
                            }
                        } else {
                            core.getLogger().warning("Nieznany enchant w config-lvl.yml: " + ep[0]);
                        }
                    }
                }
                default -> { }
            }
        }

        item.setItemMeta(meta);
        return item;
    }

    private Enchantment resolveEnchantment(String rawName) {
        String upper = rawName.toUpperCase(Locale.ROOT);
        Enchantment byName = Enchantment.getByName(upper);
        if (byName != null) return byName;

        NamespacedKey key = NamespacedKey.fromString(rawName.toLowerCase(Locale.ROOT));
        if (key == null) {
            key = NamespacedKey.minecraft(rawName.toLowerCase(Locale.ROOT));
        }
        return Registry.ENCHANTMENT.get(key);
    }

    private String serializeItem(ItemStack item) {
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             BukkitObjectOutputStream oos = new BukkitObjectOutputStream(baos)) {
            oos.writeObject(item);
            oos.flush();
            return Base64.getEncoder().encodeToString(baos.toByteArray());
        } catch (IOException e) {
            core.getLogger().warning("Blad serializacji przedmiotu: " + e.getMessage());
            return "";
        }
    }

    private ItemStack deserializeItem(String base64) {
        try {
            byte[] data = Base64.getDecoder().decode(base64);
            try (ByteArrayInputStream bais = new ByteArrayInputStream(data);
                 BukkitObjectInputStream ois = new BukkitObjectInputStream(bais)) {
                Object obj = ois.readObject();
                return (obj instanceof ItemStack stack) ? stack : null;
            }
        } catch (IOException | ClassNotFoundException | IllegalArgumentException e) {
            return null;
        }
    }

    private boolean hasAccess(Player p, pCore.PlayerData data, int reqLvl, String permission) {
        if (data != null && data.lvl >= reqLvl) {
            return true;
        }
        return permission != null
                && !permission.isEmpty()
                && !permission.equalsIgnoreCase("none")
                && p.hasPermission(permission);
    }

    private String c(Player p, String path) {
        String msg = lvlConfig.getString(path, "&cError: " + path);
        if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI") && p != null) {
            msg = PlaceholderAPI.setPlaceholders(p, msg);
        }
        return ChatColor.translateAlternateColorCodes('&', msg);
    }

    private String c(String path) {
        return ChatColor.translateAlternateColorCodes('&', lvlConfig.getString(path, "&cError: " + path));
    }

    private boolean isCorrectTool(Material tool, Material block) {
        String tName = tool.name();
        if (!tName.endsWith("_PICKAXE")) return false;
        String bName = block.name();
        if (bName.contains("IRON_ORE") || bName.contains("LAPIS_ORE") || bName.contains("COPPER_ORE")) {
            return !tName.startsWith("WOODEN") && !tName.startsWith("GOLDEN");
        }
        if (bName.contains("DIAMOND_ORE") || bName.contains("EMERALD_ORE") || bName.contains("GOLD_ORE") || bName.contains("REDSTONE_ORE")) {
            return tName.startsWith("IRON") || tName.startsWith("DIAMOND") || tName.startsWith("NETHERITE");
        }
        if (block == Material.OBSIDIAN || block == Material.CRYING_OBSIDIAN || block == Material.ANCIENT_DEBRIS) {
            return tName.startsWith("DIAMOND") || tName.startsWith("NETHERITE");
        }
        return true;
    }

    @Override
    public boolean onCommand(CommandSender s, Command cmd, String l, String[] a) {
        if (cmd.getName().equalsIgnoreCase("pcore")) {
            if (!s.hasPermission("pcore.admin")) {
                s.sendMessage(prefix + color("&cMasz za male uprawnienia!"));
                return true;
            }
            if (a.length == 0) {
                s.sendMessage(color("&6&lpCore &8- &7System Zarzadzania"));
                s.sendMessage(color("&e/pcore reload &8- &7Przeladowuje konfiguracje"));
                s.sendMessage(color("&e/pcore setlvl <nick> <lvl> &8- &7Ustawia poziom gracza"));
                s.sendMessage(color("&e/pcore addxp <nick> <xp> &8- &7Dodaje XP graczowi"));
                s.sendMessage(color("&e/pcore daj <nick> &8- &7Wrecza przedmiot Ratataj"));
                return true;
            }
            if (a[0].equalsIgnoreCase("reload")) {
                core.reloadConfig();
                s.sendMessage(prefix + color("&aWszystkie konfiguracje pCore zostaly przeladowane!"));
                return true;
            }
            if (a[0].equalsIgnoreCase("setlvl")) {
                if (a.length < 3) {
                    s.sendMessage(prefix + color("&cPoprawne uzycie: /pcore setlvl <nick> <lvl>"));
                    return true;
                }
                Player target = Bukkit.getPlayer(a[1]);
                if (target == null) {
                    s.sendMessage(prefix + color("&cGracz jest offline!"));
                    return true;
                }
                try {
                    int newLvl = Math.max(1, Integer.parseInt(a[2]));
                    pCore.PlayerData d = core.getCache().get(target.getUniqueId());
                    if (d != null) {
                        d.lvl = newLvl;
                        double totalXpNeeded = 0;
                        for (int i = 1; i < newLvl; i++) {
                            totalXpNeeded += calculateExtoForLevel(i);
                        }
                        d.xp = totalXpNeeded;
                        d.exto = calculateExtoForLevel(newLvl);

                        savePlayerData(target.getUniqueId(), false);
                        core.updateTab(target, d);
                        s.sendMessage(prefix + color("&7Ustawiono poziom &e" + newLvl + " &7dla gracza &6" + target.getName()));
                        target.sendMessage(prefix + color("&7Administrator ustawil Twoj poziom na &e" + newLvl));
                    } else {
                        s.sendMessage(prefix + color("&cDane gracza jeszcze sie laduja, sprobuj za chwile."));
                    }
                } catch (NumberFormatException e) {
                    s.sendMessage(prefix + color("&cPoziom musi byc liczba!"));
                }
                return true;
            }
            if (a[0].equalsIgnoreCase("addxp")) {
                if (a.length < 3) {
                    s.sendMessage(prefix + color("&cPoprawne uzycie: /pcore addxp <nick> <xp>"));
                    return true;
                }
                Player target = Bukkit.getPlayer(a[1]);
                if (target == null) {
                    s.sendMessage(prefix + color("&cGracz jest offline!"));
                    return true;
                }
                try {
                    double amount = Double.parseDouble(a[2].replace(",", "."));
                    if (amount <= 0) {
                        s.sendMessage(prefix + color("&cIlosc XP musi byc wieksza od 0!"));
                        return true;
                    }

                    pCore.PlayerData d = core.getCache().get(target.getUniqueId());
                    if (d != null) {
                        d.xp += amount;

                        double used = 0;
                        for (int i = 1; i < d.lvl; i++) {
                            used += calculateExtoForLevel(i);
                        }

                        boolean leveledUp = false;
                        while (d.xp - used >= d.exto) {
                            used += d.exto;
                            d.lvl++;
                            d.exto = calculateExtoForLevel(d.lvl);
                            handleLevelUp(target, d);
                            leveledUp = true;
                        }

                        savePlayerData(target.getUniqueId(), false);
                        if (leveledUp) {
                            core.updateTab(target, d);
                        }

                        String formattedXp = String.format(Locale.US, "%.1f", amount);
                        String formattedTotal = String.format(Locale.US, "%.1f", d.xp);
                        s.sendMessage(prefix + color("&7Dodano &a+" + formattedXp + " XP &7graczowi &6" + target.getName() + " &8(&7Lvl: &e" + d.lvl + "&8)"));

                        String receivedMsg = c(target, "messages.xp-received")
                                .replace("%prefix%", prefix)
                                .replace("%xp%", formattedXp)
                                .replace("%total%", formattedTotal)
                                .replace("%lvl%", String.valueOf(d.lvl));
                        target.sendMessage(receivedMsg);
                    } else {
                        s.sendMessage(prefix + color("&cDane gracza jeszcze sie laduja, sprobuj za chwile."));
                    }
                } catch (NumberFormatException e) {
                    s.sendMessage(prefix + color("&cIlosc XP musi byc liczba!"));
                }
                return true;
            }
            if (a[0].equalsIgnoreCase("daj")) {
                if (a.length < 2) {
                    s.sendMessage(prefix + color("&cPoprawne uzycie: /pcore daj <nick>"));
                    return true;
                }
                Player target = Bukkit.getPlayer(a[1]);
                if (target == null) {
                    s.sendMessage(prefix + color("&cGracz jest offline!"));
                    return true;
                }
                target.getInventory().addItem(RatatajHandler.getRatataj());
                s.sendMessage(prefix + color("&7Wreczono &6Ratataja &7graczowi &e" + target.getName()));
                return true;
            }
        }

        if (!(s instanceof Player p)) return true;

        if (cmd.getName().equalsIgnoreCase("lvl")) {
            if (a.length == 0) {
                showLevelInfo(p, p);
                return true;
            }
            switch (a[0].toLowerCase(Locale.ROOT)) {
                case "help" -> showHelp(p);
                case "bonus" -> openBonusMenu(p);
                case "prefix" -> openPrefixMenu(p);
                case "odbierz" -> openStorageMenu(p);
                case "top" -> showTop(p);
                default -> {
                    Player target = Bukkit.getPlayer(a[0]);
                    if (target != null) showLevelInfo(p, target);
                    else s.sendMessage(prefix + c(p, "messages.player-not-found"));
                }
            }
            return true;
        }
        return false;
    }


    @Override
    public List<String> onTabComplete(CommandSender s, Command cmd, String l, String[] a) {
        if (cmd.getName().equalsIgnoreCase("pcore")) {
            if (!s.hasPermission("pcore.admin")) return Collections.emptyList();
            if (a.length == 1) {
                return Arrays.asList("reload", "setlvl", "addxp", "daj").stream()
                        .filter(opt -> opt.startsWith(a[0].toLowerCase(Locale.ROOT)))
                        .collect(Collectors.toList());
            }
            if (a.length == 2 && (a[0].equalsIgnoreCase("daj") || a[0].equalsIgnoreCase("setlvl") || a[0].equalsIgnoreCase("addxp"))) {
                return null;
            }
            if (a.length == 3 && a[0].equalsIgnoreCase("setlvl")) {
                return Arrays.asList("1", "10", "20", "50", "100");
            }
            if (a.length == 3 && a[0].equalsIgnoreCase("addxp")) {
                return Arrays.asList("50", "100", "250", "500", "1000");
            }
        }
        if (cmd.getName().equalsIgnoreCase("lvl") && a.length == 1) {
            List<String> opts = new ArrayList<>(Arrays.asList("help", "bonus", "prefix", "odbierz", "top"));
            for (Player online : Bukkit.getOnlinePlayers()) opts.add(online.getName());
            return opts.stream()
                    .filter(opt -> opt.toLowerCase(Locale.ROOT).startsWith(a[0].toLowerCase(Locale.ROOT)))
                    .collect(Collectors.toList());
        }
        return Collections.emptyList();
    }

    private void showLevelInfo(Player viewer, Player target) {
        pCore.PlayerData d = core.getCache().get(target.getUniqueId());
        if (d == null) return;
        double used = 0;
        for (int i = 1; i < d.lvl; i++) used += calculateExtoForLevel(i);
        double prog = Math.max(0.0, d.xp - used);
        int perc = (d.exto > 0) ? (int) ((prog / d.exto) * 100) : 0;

        for (String line : lvlConfig.getStringList("messages.stats-format")) {
            String formatted = line
                    .replace("%prefix%", prefix)
                    .replace("%player%", target.getName())
                    .replace("%lvl%", String.valueOf(d.lvl))
                    .replace("%total%", String.format(Locale.US, "%.1f", d.xp))
                    .replace("%prog%", String.valueOf((int) prog))
                    .replace("%exto%", String.valueOf((int) d.exto))
                    .replace("%perc%", String.valueOf(perc));

            if (Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
                formatted = PlaceholderAPI.setPlaceholders(target, formatted);
            }
            viewer.sendMessage(ChatColor.translateAlternateColorCodes('&', formatted));
        }
    }

    private void showHelp(Player p) {
        p.sendMessage(c(p, "messages.help.header").replace("%prefix%", prefix));
        p.sendMessage(c(p, "messages.help.stats"));
        p.sendMessage(c(p, "messages.help.bonus"));
        p.sendMessage(c(p, "messages.help.claim"));
        p.sendMessage(c(p, "messages.help.top"));
        p.sendMessage(c(p, "messages.help.rewards-title"));

        for (Map.Entry<Integer, RewardData> entry : levelRewards.entrySet()) {
            RewardData rd = entry.getValue();
            TextComponent message = new TextComponent(c(p, "messages.help.reward-list-prefix").replace("%req_lvl%", String.valueOf(entry.getKey())));
            TextComponent rewardName = new TextComponent(ChatColor.translateAlternateColorCodes('&', "&f" + rd.name));

            StringBuilder tooltip = new StringBuilder(c(p, "messages.help.hover.header") + "\n");
            if (rd.money > 0) tooltip.append(c(p, "messages.help.hover.money").replace("%money%", String.valueOf(rd.money))).append("\n");
            if (rd.prefixReward != null) tooltip.append(color("&7Prefix: &f" + rd.prefixReward.prefix + "\n"));
            if (!rd.items.isEmpty()) {
                tooltip.append(c(p, "messages.help.hover.items-title")).append("\n");
                for (ItemStack is : rd.items) {
                    tooltip.append(c(p, "messages.help.hover.item-format")
                            .replace("%amt%", String.valueOf(is.getAmount()))
                            .replace("%item%", is.getType().name())).append("\n");
                }
            }
            if (!rd.effects.isEmpty()) {
                tooltip.append(c(p, "messages.help.hover.bonus-title")).append("\n");
                for (BonusEffect be : rd.effects) {
                    tooltip.append(c(p, "messages.help.hover.bonus-format").replace("%bonus%", be.displayName)).append("\n");
                }
            }

            rewardName.setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new ComponentBuilder(tooltip.toString()).create()));
            message.addExtra(rewardName);
            p.spigot().sendMessage(message);
        }
    }

    private void handleLevelUp(Player player, pCore.PlayerData data) {
        player.sendTitle(c(player, "messages.levelup.title"), c(player, "messages.levelup.subtitle").replace("%lvl%", String.valueOf(data.lvl)), 10, 40, 10);
        spawnFirework(player.getLocation());
        RewardData rd = levelRewards.get(data.lvl);
        if (rd != null) {
            player.sendMessage(prefix + c(player, "messages.levelup.reward-msg"));
            if (rd.prefixReward != null) {
                player.sendMessage(prefix + c(player, "messages.levelup.prefix-receive")
                        .replace("%prefix_reward%", color(rd.prefixReward.prefix)));
            }
            if (core.getEcon() != null && rd.money > 0) {
                core.getEcon().depositPlayer(player, rd.money);
                player.sendMessage(c(player, "messages.levelup.money-receive").replace("%money%", String.valueOf(rd.money)));
            }
            for (ItemStack is : rd.items) {
                addItemToStorage(player.getUniqueId(), is);
            }
        }
    }

    private void openBonusMenu(Player p) {
        Inventory inv = Bukkit.createInventory(null, 27, c(p, "messages.gui.bonus-title"));
        pCore.PlayerData data = core.getCache().get(p.getUniqueId());
        if (data == null) return;
        for (BonusEffect be : allBonusEffects.values()) {
            boolean unl = hasAccess(p, data, be.reqLvl, be.permission);
            ItemStack item = new ItemStack(unl ? Material.LIME_STAINED_GLASS_PANE : Material.RED_STAINED_GLASS_PANE);
            ItemMeta m = item.getItemMeta();
            if (m != null) {
                m.setDisplayName(c(p, "messages.gui.bonus-item-name")
                        .replace("%bonus%", be.displayName)
                        .replace("%status%", unl ? c(p, "messages.gui.status-unlocked") : c(p, "messages.gui.status-locked")));
                m.setLore(Arrays.asList(
                        c(p, "messages.gui.bonus-req").replace("%req_lvl%", String.valueOf(be.reqLvl)),
                        unl ? c(p, "messages.gui.bonus-click-toggle") : c(p, "messages.gui.bonus-click-locked")
                ));
                item.setItemMeta(m);
            }
            inv.setItem(be.slot, item);
        }
        p.openInventory(inv);
    }

    private void openPrefixMenu(Player p) {
        Inventory inv = Bukkit.createInventory(null, 27, color("&8Wybór Prefixu"));
        pCore.PlayerData data = core.getCache().get(p.getUniqueId());
        if (data == null) return;

        String currentPrefix = data.prefix != null ? data.prefix : "";
        for (PrefixReward pr : allPrefixes.values()) {
            boolean unl = hasAccess(p, data, pr.reqLvl, pr.permission);
            boolean active = !currentPrefix.isEmpty() && pr.prefix.equals(currentPrefix);

            Material mat = !unl ? Material.RED_STAINED_GLASS_PANE : (active ? Material.NETHER_STAR : Material.NAME_TAG);
            ItemStack item = new ItemStack(mat);
            ItemMeta m = item.getItemMeta();
            if (m != null) {
                m.setDisplayName(color(pr.prefix + (active ? " &a(Aktywny)" : "")));
                m.setLore(Arrays.asList(
                        color("&7Wymagany poziom: &e" + pr.reqLvl),
                        color(!unl ? "&cZablokowany!" : (active ? "&eKliknij, aby zdjąć" : "&aKliknij, aby ustawić"))
                ));
                item.setItemMeta(m);
            }
            inv.setItem(pr.slot, item);
        }
        p.openInventory(inv);
    }

    private void showTop(Player p) {
        for (Player online : Bukkit.getOnlinePlayers()) {
            savePlayerData(online.getUniqueId(), false);
        }
        UUID viewerId = p.getUniqueId();

        Bukkit.getScheduler().runTaskAsynchronously(core, () -> {
            List<TopEntry> entries = new ArrayList<>();
            synchronized (core.getDbLock()) {
                Connection conn = core.getSql();
                if (conn == null) return;
                try (PreparedStatement ps = conn.prepareStatement("SELECT uuid, lvl FROM players ORDER BY lvl DESC, xp DESC LIMIT 10");
                     ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        UUID uuid = UUID.fromString(rs.getString("uuid"));
                        String name = Bukkit.getOfflinePlayer(uuid).getName();
                        entries.add(new TopEntry(name != null ? name : "Nieznany", rs.getInt("lvl")));
                    }
                } catch (SQLException e) {
                    core.getLogger().warning("Blad pobierania TOP: " + e.getMessage());
                    return;
                }
            }

            Bukkit.getScheduler().runTask(core, () -> {
                Player viewer = Bukkit.getPlayer(viewerId);
                if (viewer == null || !viewer.isOnline()) return;
                viewer.sendMessage(c(viewer, "messages.top.header"));
                int pos = 1;
                for (TopEntry entry : entries) {
                    TextComponent line = new TextComponent(c(viewer, "messages.top.format")
                            .replace("%pos%", String.valueOf(pos++))
                            .replace("%player%", entry.name)
                            .replace("%lvl%", String.valueOf(entry.lvl)));
                    line.setClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND, entry.name));
                    viewer.spigot().sendMessage(line);
                }
            });
        });
    }

    private void openStorageMenu(Player p) {
        UUID playerId = p.getUniqueId();
        Bukkit.getScheduler().runTaskAsynchronously(core, () -> {
            List<ItemStack> items = new ArrayList<>();
            synchronized (core.getDbLock()) {
                Connection conn = core.getSql();
                if (conn == null) return;
                try (PreparedStatement ps = conn.prepareStatement("SELECT material, amount, data FROM storage WHERE uuid = ?")) {
                    ps.setString(1, playerId.toString());
                    try (ResultSet rs = ps.executeQuery()) {
                        while (rs.next()) {
                            String b64 = rs.getString("data");
                            ItemStack stack = (b64 != null && !b64.isEmpty()) ? deserializeItem(b64) : null;
                            if (stack == null) {
                                Material mat = Material.matchMaterial(rs.getString("material"));
                                if (mat != null) {
                                    stack = new ItemStack(mat, Math.max(1, rs.getInt("amount")));
                                }
                            }
                            if (stack != null) items.add(stack);
                        }
                    }
                } catch (SQLException e) {
                    core.getLogger().warning("Blad odczytu schowka: " + e.getMessage());
                    return;
                }
            }

            Bukkit.getScheduler().runTask(core, () -> {
                Player viewer = Bukkit.getPlayer(playerId);
                if (viewer == null || !viewer.isOnline()) return;
                if (items.isEmpty()) {
                    viewer.sendMessage(prefix + c(viewer, "messages.storage-empty"));
                    return;
                }
                Inventory inv = Bukkit.createInventory(null, 27, c(viewer, "messages.gui.storage-title"));
                for (ItemStack item : items) inv.addItem(item);
                viewer.openInventory(inv);
            });
        });
    }

    private void addItemToStorage(UUID u, ItemStack stack) {
        if (stack == null || stack.getType() == Material.AIR) return;
        String b64 = serializeItem(stack);
        Bukkit.getScheduler().runTaskAsynchronously(core, () -> {
            synchronized (core.getDbLock()) {
                Connection conn = core.getSql();
                if (conn == null) return;
                try (PreparedStatement ps = conn.prepareStatement("INSERT INTO storage (uuid, material, amount, data) VALUES (?, ?, ?, ?)")) {
                    ps.setString(1, u.toString());
                    ps.setString(2, stack.getType().name());
                    ps.setInt(3, stack.getAmount());
                    ps.setString(4, b64);
                    ps.executeUpdate();
                } catch (SQLException e) {
                    core.getLogger().warning("Blad zapisu do schowka: " + e.getMessage());
                }
            }
        });
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent e) {
        String title = e.getView().getTitle();
        if (title.equals(c("messages.gui.bonus-title"))) {
            e.setCancelled(true);
            BonusEffect be = allBonusEffects.get(e.getSlot());
            if (be == null || !(e.getWhoClicked() instanceof Player p)) return;
            pCore.PlayerData d = core.getCache().get(p.getUniqueId());
            if (d == null || !hasAccess(p, d, be.reqLvl, be.permission)) return;
            if (p.hasPotionEffect(be.type)) p.removePotionEffect(be.type);
            else p.addPotionEffect(new PotionEffect(be.type, Integer.MAX_VALUE, be.amp, false, false));
            openBonusMenu(p);
            return;
        }

        if (title.equals(color("&8Wybór Prefixu"))) {
            e.setCancelled(true);
            PrefixReward pr = allPrefixes.get(e.getSlot());
            if (pr == null || !(e.getWhoClicked() instanceof Player p)) return;
            pCore.PlayerData d = core.getCache().get(p.getUniqueId());
            if (d == null || !hasAccess(p, d, pr.reqLvl, pr.permission)) return;

            String currentPrefix = d.prefix != null ? d.prefix : "";
            if (!currentPrefix.isEmpty() && pr.prefix.equals(currentPrefix)) {
                d.prefix = "";
                p.sendMessage(prefix + color("&7Zdjęto aktywny prefix."));
            } else {
                d.prefix = pr.prefix;
                p.sendMessage(prefix + color("&7Ustawiono prefix: " + pr.prefix));
            }

            savePlayerData(p.getUniqueId(), false);
            core.updateTab(p, d);
            openPrefixMenu(p);
            return;
        }

        if (title.equals(c("messages.gui.storage-title"))) {
            int topSize = e.getInventory().getSize();
            boolean clickedTop = e.getRawSlot() < topSize;

            if (!clickedTop) {
                if (e.getAction() == InventoryAction.MOVE_TO_OTHER_INVENTORY) {
                    e.setCancelled(true);
                }
                return;
            }

            switch (e.getAction()) {
                case PICKUP_ALL, PICKUP_SOME, PICKUP_HALF, PICKUP_ONE, MOVE_TO_OTHER_INVENTORY -> {
                    // Pozwol graczowi wyjac nagrode ze schowka
                }
                default -> e.setCancelled(true);
            }
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent e) {
        if (!e.getView().getTitle().equals(c("messages.gui.storage-title"))) return;
        int topSize = e.getInventory().getSize();
        for (int rawSlot : e.getRawSlots()) {
            if (rawSlot < topSize) {
                e.setCancelled(true);
                return;
            }
        }
    }

    @EventHandler
    public void onInventoryClose(InventoryCloseEvent e) {
        if (!e.getView().getTitle().equals(c("messages.gui.storage-title"))) return;
        UUID playerId = e.getPlayer().getUniqueId();
        ItemStack[] contents = e.getInventory().getContents().clone();
        Bukkit.getScheduler().runTaskAsynchronously(core, () -> {
            synchronized (core.getDbLock()) {
                Connection conn = core.getSql();
                if (conn == null) return;
                try {
                    try (PreparedStatement del = conn.prepareStatement("DELETE FROM storage WHERE uuid = ?")) {
                        del.setString(1, playerId.toString());
                        del.executeUpdate();
                    }
                    try (PreparedStatement ins = conn.prepareStatement("INSERT INTO storage (uuid, material, amount, data) VALUES (?, ?, ?, ?)")) {
                        for (ItemStack is : contents) {
                            if (is != null && is.getType() != Material.AIR) {
                                ins.setString(1, playerId.toString());
                                ins.setString(2, is.getType().name());
                                ins.setInt(3, is.getAmount());
                                ins.setString(4, serializeItem(is));
                                ins.executeUpdate();
                            }
                        }
                    }
                } catch (SQLException ex) {
                    core.getLogger().warning("Blad aktualizacji schowka: " + ex.getMessage());
                }
            }
        });
    }

    private void giveXp(Player p, double baseAmount) {
        if (baseAmount <= 0) return;
        pCore.PlayerData d = core.getCache().get(p.getUniqueId());
        if (d == null) return;

        double xp = baseAmount * getLevelXpMultiplier(d.lvl);
        if (p.hasPermission("pcore.vip") || p.hasPermission("rp.vip")) {
            xp *= lvlConfig.getDouble("settings.vip-multiplier", 1.1);
        }
        d.xp += xp;


        double used = 0;
        for (int i = 1; i < d.lvl; i++) used += calculateExtoForLevel(i);

        boolean leveledUp = false;
        while (d.xp - used >= d.exto) {
            used += d.exto;
            d.lvl++;
            d.exto = calculateExtoForLevel(d.lvl);
            handleLevelUp(p, d);
            leveledUp = true;
        }

        if (leveledUp) {
            savePlayerData(p.getUniqueId(), false);
            core.updateTab(p, d);
        }

        String actionMsg = c(p, "messages.actionbar-xp")
                .replace("%xp%", String.format(Locale.US, "%.1f", xp))
                .replace("%total%", String.valueOf((int) d.xp));
        p.spigot().sendMessage(ChatMessageType.ACTION_BAR, new TextComponent(actionMsg));
    }

    @EventHandler
    public void onMine(BlockBreakEvent e) {
        Player p = e.getPlayer();
        Material m = e.getBlock().getType();
        ItemStack hand = p.getInventory().getItemInMainHand();
        Material tool = hand.getType();

        if (baseXP.containsKey(m)) {
            if (!isCorrectTool(tool, m)) {
                p.spigot().sendMessage(ChatMessageType.ACTION_BAR, new TextComponent(c(p, "messages.wrong-tool")));
                return;
            }
            if (placedBlocks.contains(serializeLoc(e.getBlock().getLocation()))) return;
            if (hand.containsEnchantment(Enchantment.SILK_TOUCH)) return;
            giveXp(p, baseXP.get(m));
            return;
        }

        if (woodXP.containsKey(m)) {
            if (placedBlocks.contains(serializeLoc(e.getBlock().getLocation()))) return;
            if (hand.containsEnchantment(Enchantment.SILK_TOUCH)) return;
            giveXp(p, woodXP.get(m));
            return;
        }

        if (cropXP.containsKey(m)) {
            if (e.getBlock().getBlockData() instanceof Ageable ageable && ageable.getAge() < ageable.getMaximumAge()) {
                return;
            }
            giveXp(p, cropXP.get(m));
        }
    }

    @EventHandler
    public void onMobKill(EntityDeathEvent e) {
        Player killer = e.getEntity().getKiller();
        if (killer == null) return;
        Double amount = mobXP.get(e.getEntityType());
        if (amount != null && amount > 0) {
            giveXp(killer, amount);
        }
    }

    @EventHandler
    public void onFish(PlayerFishEvent e) {
        if (!fishingEnabled) return;
        if (e.getState() != PlayerFishEvent.State.CAUGHT_FISH) return;
        if (!(e.getCaught() instanceof Item caughtItem)) return;

        Material mat = caughtItem.getItemStack().getType();
        double amount = fishingXP.getOrDefault(mat, fishingDefaultXP);
        if (amount > 0) {
            giveXp(e.getPlayer(), amount);
        }
    }

    @EventHandler
    public void onPlace(BlockPlaceEvent e) {
        Material type = e.getBlock().getType();
        if (baseXP.containsKey(type) || woodXP.containsKey(type)) {
            String loc = serializeLoc(e.getBlock().getLocation());
            if (loc.isEmpty()) return;
            placedBlocks.add(loc);
            Bukkit.getScheduler().runTaskAsynchronously(core, () -> {
                synchronized (core.getDbLock()) {
                    Connection conn = core.getSql();
                    if (conn == null) return;
                    try (PreparedStatement ps = conn.prepareStatement("INSERT OR IGNORE INTO placed_blocks (location) VALUES (?)")) {
                        ps.setString(1, loc);
                        ps.executeUpdate();
                    } catch (SQLException ex) {
                        core.getLogger().warning("Blad zapisu placed_blocks: " + ex.getMessage());
                    }
                }
            });
        }
    }

    @EventHandler
    public void onDmg(EntityDamageByEntityEvent e) {
        if (e.getDamager() instanceof Firework) {
            e.setCancelled(true);
        }
    }

    public void savePlayerData(UUID u, boolean remove) {
        savePlayerData(u, remove, core.isEnabled());
    }

    public void savePlayerData(UUID u, boolean remove, boolean async) {
        pCore.PlayerData d = remove ? core.getCache().remove(u) : core.getCache().get(u);
        if (d == null) return;

        Runnable task = () -> {
            synchronized (core.getDbLock()) {
                Connection conn = core.getSql();
                if (conn == null) return;
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO players (uuid, xp, lvl, exto, female, prefix) VALUES (?, ?, ?, ?, ?, ?) " +
                                "ON CONFLICT(uuid) DO UPDATE SET xp=excluded.xp, lvl=excluded.lvl, exto=excluded.exto, female=excluded.female, prefix=excluded.prefix")) {
                    ps.setString(1, u.toString());
                    ps.setDouble(2, d.xp);
                    ps.setInt(3, d.lvl);
                    ps.setDouble(4, d.exto);
                    ps.setInt(5, d.isFemale ? 1 : 0);
                    ps.setString(6, d.prefix != null ? d.prefix : "");
                    ps.executeUpdate();
                } catch (SQLException ex) {
                    core.getLogger().warning("Blad zapisu gracza " + u + ": " + ex.getMessage());
                }
            }
        };

        if (async && core.isEnabled()) {
            Bukkit.getScheduler().runTaskAsynchronously(core, task);
        } else {
            task.run();
        }
    }

    private double getLevelXpMultiplier(int lvl) {
        double lastMatch = 1.0;
        for (LevelMultiplierRange r : levelMultipliers) {
            if (lvl >= r.min && lvl <= r.max) {
                return r.multiplier;
            }
            if (lvl > r.max) {
                lastMatch = r.multiplier;
            }
        }
        return lastMatch;
    }


    private double calculateExtoForLevel(int l) {
        double base = lvlConfig.getDouble("settings.xp-per-level-base", 75.0);
        return ((l / 4.0) + base * Math.pow(2, l / 7.0)) * 0.5;
    }

    private String color(String s) {
        return s == null ? "" : ChatColor.translateAlternateColorCodes('&', s);
    }

    private String serializeLoc(Location l) {
        if (l == null || l.getWorld() == null) return "";
        return l.getWorld().getName() + ":" + l.getBlockX() + ":" + l.getBlockY() + ":" + l.getBlockZ();
    }

    private void spawnFirework(Location l) {
        if (l == null || l.getWorld() == null) return;
        Firework fw = l.getWorld().spawn(l, Firework.class);
        FireworkMeta m = fw.getFireworkMeta();
        m.addEffect(FireworkEffect.builder().withColor(Color.YELLOW).build());
        fw.setFireworkMeta(m);
    }
    private record LevelMultiplierRange(int min, int max, double multiplier) { }


    private record TopEntry(String name, int lvl) { }

    private static class RewardData {
        String name;
        List<ItemStack> items;
        double money;
        List<BonusEffect> effects;
        PrefixReward prefixReward;

        RewardData(String n, List<ItemStack> i, double m, List<BonusEffect> e, PrefixReward p) {
            name = n;
            items = i;
            money = m;
            effects = e;
            prefixReward = p;
        }
    }

    private static class BonusEffect {
        PotionEffectType type;
        int slot, amp, reqLvl;
        String displayName;
        String permission;

        BonusEffect(PotionEffectType t, int s, int a, String d, int r, String permission) {
            type = t;
            slot = s;
            amp = a;
            displayName = d;
            reqLvl = r;
            this.permission = permission;
        }
    }

    private static class PrefixReward {
        int slot, reqLvl;
        String prefix;
        String permission;

        PrefixReward(int s, String p, int r, String permission) {
            slot = s;
            prefix = p;
            reqLvl = r;
            this.permission = permission;
        }
    }
}
