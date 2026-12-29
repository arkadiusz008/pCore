package pl.sula008.pCore;

import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

import java.io.File;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public class PomocManager implements CommandExecutor, Listener {

    private final pCore core;
    private File configFile;
    private FileConfiguration config;

    private MenuDefinition rootMenu;

    public PomocManager(pCore core) {
        this.core = core;
        reload();
    }

    public void reload() {
        configFile = new File(core.getDataFolder(), "config-pomoc.yml");
        if (!configFile.exists()) {
            core.saveResource("config-pomoc.yml", false);
        }
        config = YamlConfiguration.loadConfiguration(configFile);

        ConfigurationSection guiSec = config.getConfigurationSection("gui");
        ConfigurationSection itemsSec = config.getConfigurationSection("items");
        this.rootMenu = parseMenu(guiSec, itemsSec, null, "&8&lMenu Pomocy", 27);
    }

    private MenuDefinition parseMenu(
            ConfigurationSection guiSec,
            ConfigurationSection itemsSec,
            MenuDefinition parent,
            String defaultTitle,
            int defaultSize
    ) {
        String title = color(guiSec != null ? guiSec.getString("title", defaultTitle) : defaultTitle);
        int rawSize = guiSec != null ? guiSec.getInt("size", defaultSize) : defaultSize;
        int size = normalizeSize(rawSize);

        ConfigurationSection fillerSec = guiSec != null ? guiSec.getConfigurationSection("filler") : null;
        boolean fillerEnabled = fillerSec == null || fillerSec.getBoolean("enabled", true);
        ItemStack fillerItem = fillerEnabled ? buildFillerItem(fillerSec) : null;

        BackButton backButton = null;
        if (parent != null) {
            ConfigurationSection backSec = guiSec != null ? guiSec.getConfigurationSection("back-button") : null;
            boolean backEnabled = backSec == null || backSec.getBoolean("enabled", true);
            if (backEnabled) {
                int backSlot = backSec != null ? backSec.getInt("slot", size - 1) : (size - 1);
                if (backSlot < 0 || backSlot >= size) {
                    backSlot = size - 1;
                }
                ItemStack backItem = buildBackItem(backSec);
                backButton = new BackButton(backSlot, backItem);
            }
        }

        Map<Integer, MenuEntry> entries = new HashMap<>();
        if (itemsSec != null) {
            for (String key : itemsSec.getKeys(false)) {
                ConfigurationSection itemSec = itemsSec.getConfigurationSection(key);
                if (itemSec == null) continue;

                int slot = itemSec.contains("slot") ? itemSec.getInt("slot", -1) : parseIntSafe(key, -1);
                if (slot < 0 || slot >= size) {
                    core.getLogger().warning("config-pomoc.yml: nieprawidlowy slot '" + key + "' dla rozmiaru GUI " + size);
                    continue;
                }

                ItemStack built = buildItem(key, itemSec);
                if (built == null) continue;

                MenuDefinition submenu = null;
                ConfigurationSection subSec = itemSec.getConfigurationSection("submenu");
                if (subSec != null) {
                    String subTitle = subSec.getString("title", title + " &7> " + itemSec.getString("name", key));
                    int subSize = subSec.getInt("size", size);
                    ConfigurationSection subItems = subSec.getConfigurationSection("items");
                    submenu = parseMenu(subSec, subItems, null, subTitle, subSize);
                }

                String commandToRun = itemSec.getString("command", "");
                Map<ClickActionSlot, ClickActionType> actions = parseClickActions(
                        itemSec.getConfigurationSection("click-actions"),
                        submenu,
                        commandToRun
                );

                entries.put(slot, new MenuEntry(built, submenu, commandToRun, actions));
            }
        }

        MenuDefinition def = new MenuDefinition(title, size, fillerEnabled, fillerItem, backButton, entries);
        def.parent = parent;
        if (def.backButton == null && parent != null) {
            def.backButton = new BackButton(size - 1, buildBackItem(null));
        }
        for (MenuEntry entry : entries.values()) {
            if (entry.submenu != null) {
                linkParent(entry.submenu, def);
            }
        }
        return def;
    }

    private Map<ClickActionSlot, ClickActionType> parseClickActions(
            ConfigurationSection sec,
            MenuDefinition submenu,
            String commandToRun
    ) {
        Map<ClickActionSlot, ClickActionType> map = new EnumMap<>(ClickActionSlot.class);

        ClickActionType fallback = ClickActionType.NONE;
        if (submenu != null) {
            fallback = ClickActionType.OPEN;
        } else if (commandToRun != null && !commandToRun.isBlank()) {
            fallback = ClickActionType.CMD;
        }

        map.put(ClickActionSlot.LEFT, fallback);
        map.put(ClickActionSlot.RIGHT, ClickActionType.NONE);
        map.put(ClickActionSlot.MIDDLE, ClickActionType.NONE);

        if (sec != null) {
            if (sec.contains("left")) {
                map.put(ClickActionSlot.LEFT, ClickActionType.parse(sec.getString("left"), fallback));
            }
            if (sec.contains("right")) {
                map.put(ClickActionSlot.RIGHT, ClickActionType.parse(sec.getString("right"), ClickActionType.NONE));
            }
            if (sec.contains("middle")) {
                map.put(ClickActionSlot.MIDDLE, ClickActionType.parse(sec.getString("middle"), ClickActionType.NONE));
            }
        }
        return map;
    }

    private void linkParent(MenuDefinition submenu, MenuDefinition parent) {
        submenu.parent = parent;
        if (submenu.backButton == null) {
            submenu.backButton = new BackButton(submenu.size - 1, buildBackItem(null));
        }
        for (MenuEntry entry : submenu.entries.values()) {
            if (entry.submenu != null) {
                linkParent(entry.submenu, submenu);
            }
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            List<String> lines = config.getStringList("pomoc-wiadomosc");
            if (lines.isEmpty()) {
                sender.sendMessage(color("&eKomenda /pomoc jest dostepna w grze."));
            } else {
                for (String line : lines) {
                    sender.sendMessage(color(line));
                }
            }
            return true;
        }

        openMenu(player, rootMenu);
        return true;
    }

    public void openMenu(Player player) {
        openMenu(player, rootMenu);
    }

    private void openMenu(Player player, MenuDefinition menu) {
        if (menu == null) return;

        PomocHolder holder = new PomocHolder(menu);
        Inventory inv = Bukkit.createInventory(holder, menu.size, menu.title);
        holder.setInventory(inv);

        if (menu.fillerEnabled && menu.fillerItem != null) {
            for (int i = 0; i < menu.size; i++) {
                inv.setItem(i, menu.fillerItem.clone());
            }
        }

        for (Map.Entry<Integer, MenuEntry> e : menu.entries.entrySet()) {
            inv.setItem(e.getKey(), e.getValue().item.clone());
        }

        if (menu.backButton != null && menu.backButton.item != null) {
            inv.setItem(menu.backButton.slot, menu.backButton.item.clone());
        }

        player.openInventory(inv);
    }

    @EventHandler
    public void onInventoryClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof PomocHolder holder)) {
            return;
        }

        e.setCancelled(true);

        if (e.getAction() == InventoryAction.MOVE_TO_OTHER_INVENTORY
                || e.getAction() == InventoryAction.HOTBAR_SWAP
                || e.getAction() == InventoryAction.COLLECT_TO_CURSOR) {
            return;
        }

        if (!(e.getWhoClicked() instanceof Player player)) {
            return;
        }

        int rawSlot = e.getRawSlot();
        MenuDefinition current = holder.menu;
        if (rawSlot < 0 || rawSlot >= current.size) {
            return;
        }

        if (current.backButton != null && rawSlot == current.backButton.slot && current.parent != null) {
            MenuDefinition target = current.parent;
            Bukkit.getScheduler().runTask(core, () -> openMenu(player, target));
            return;
        }

        MenuEntry entry = current.entries.get(rawSlot);
        if (entry == null) {
            return;
        }

        ClickActionSlot actionSlot = mapClickType(e.getClick());
        if (actionSlot == null) {
            return;
        }

        ClickActionType actionType = entry.actions.getOrDefault(actionSlot, ClickActionType.NONE);
        executeAction(player, entry, actionType);
    }

    private ClickActionSlot mapClickType(ClickType click) {
        return switch (click) {
            case LEFT, SHIFT_LEFT, DOUBLE_CLICK -> ClickActionSlot.LEFT;
            case RIGHT, SHIFT_RIGHT -> ClickActionSlot.RIGHT;
            case MIDDLE -> ClickActionSlot.MIDDLE;
            default -> null;
        };
    }

    private void executeAction(Player player, MenuEntry entry, ClickActionType actionType) {
        switch (actionType) {
            case NONE -> {
                // Brak akcji
            }
            case OPEN -> {
                if (entry.submenu != null) {
                    MenuDefinition target = entry.submenu;
                    Bukkit.getScheduler().runTask(core, () -> openMenu(player, target));
                }
            }
            case CMD -> {
                if (entry.command != null && !entry.command.isBlank()) {
                    String cmd = entry.command.startsWith("/") ? entry.command.substring(1) : entry.command;
                    player.closeInventory();
                    Bukkit.getScheduler().runTask(core, () -> player.performCommand(cmd));
                }
            }
            case CLOSE -> Bukkit.getScheduler().runTask(core, player::closeInventory);
        }
    }

    @EventHandler
    public void onInventoryDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof PomocHolder) {
            e.setCancelled(true);
        }
    }

    private ItemStack buildBackItem(ConfigurationSection sec) {
        Material mat = sec != null
                ? parseMaterial(sec.getString("material", "ARROW"), Material.ARROW)
                : Material.ARROW;
        ItemStack item = new ItemStack(mat, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            String name = sec != null ? sec.getString("name", "&c&lPowrot") : "&c&lPowrot";
            meta.setDisplayName(color(name));

            List<String> lore = new ArrayList<>();
            if (sec != null && sec.isList("lore")) {
                for (String line : sec.getStringList("lore")) {
                    lore.add(color(line));
                }
            } else {
                lore.add(color("&7Wroc do poprzedniego menu."));
            }
            meta.setLore(lore);
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack buildFillerItem(ConfigurationSection sec) {
        if (sec == null) return null;
        Material mat = parseMaterial(sec.getString("material", "GRAY_STAINED_GLASS_PANE"), Material.GRAY_STAINED_GLASS_PANE);
        if (mat == Material.AIR) return null;

        ItemStack item = new ItemStack(mat, 1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(color(sec.getString("name", " ")));
            item.setItemMeta(meta);
        }
        return item;
    }

    private ItemStack buildItem(String key, ConfigurationSection sec) {
        String rawMat = sec.getString("material");
        Material mat = parseMaterial(rawMat, null);
        if (mat == null || mat == Material.AIR) {
            core.getLogger().warning("config-pomoc.yml: nieznany material '" + rawMat + "' w sekcji '" + key + "'");
            return null;
        }

        int amount = Math.max(1, Math.min(64, sec.getInt("amount", 1)));
        ItemStack item = new ItemStack(mat, amount);
        ItemMeta meta = item.getItemMeta();
        if (meta == null) return item;

        if (sec.contains("name")) {
            meta.setDisplayName(color(sec.getString("name", "")));
        }

        List<String> lore = new ArrayList<>();
        if (sec.isList("lore")) {
            for (String line : sec.getStringList("lore")) {
                lore.add(color(line));
            }
        } else if (sec.isString("lore")) {
            String single = sec.getString("lore", "");
            if (!single.isEmpty()) {
                for (String part : single.split("\\\\n")) {
                    lore.add(color(part));
                }
            }
        }
        if (!lore.isEmpty()) {
            meta.setLore(lore);
        }

        if (sec.getBoolean("glow", false)) {
            Enchantment glowEnch = Registry.ENCHANTMENT.get(NamespacedKey.minecraft("luck_of_the_sea"));
            if (glowEnch == null) {
                glowEnch = Enchantment.UNBREAKING;
            }
            meta.addEnchant(glowEnch, 1, true);
            meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        }

        item.setItemMeta(meta);
        return item;
    }

    private Material parseMaterial(String raw, Material fallback) {
        if (raw == null || raw.isBlank()) return fallback;
        Material mat = Material.matchMaterial(raw.trim().toUpperCase(Locale.ROOT));
        return mat != null ? mat : fallback;
    }

    private int normalizeSize(int rawSize) {
        if (rawSize <= 9) return 9;
        int clamped = Math.min(54, rawSize);
        int rounded = ((clamped + 8) / 9) * 9;
        return Math.min(54, rounded);
    }

    private int parseIntSafe(String raw, int fallback) {
        try {
            return Integer.parseInt(raw.trim());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private String color(String s) {
        return s == null ? "" : ChatColor.translateAlternateColorCodes('&', s);
    }

    private enum ClickActionSlot {
        LEFT, RIGHT, MIDDLE
    }

    private enum ClickActionType {
        NONE, OPEN, CMD, CLOSE;

        static ClickActionType parse(String raw, ClickActionType fallback) {
            if (raw == null || raw.isBlank()) return fallback;
            return switch (raw.trim().toUpperCase(Locale.ROOT)) {
                case "OPEN", "SUBMENU", "MENU" -> OPEN;
                case "CMD", "COMMAND" -> CMD;
                case "CLOSE", "EXIT" -> CLOSE;
                case "NONE", "OFF" -> NONE;
                default -> fallback;
            };
        }
    }

    private static final class MenuDefinition {
        final String title;
        final int size;
        final boolean fillerEnabled;
        final ItemStack fillerItem;
        BackButton backButton;
        final Map<Integer, MenuEntry> entries;
        MenuDefinition parent;

        MenuDefinition(
                String title,
                int size,
                boolean fillerEnabled,
                ItemStack fillerItem,
                BackButton backButton,
                Map<Integer, MenuEntry> entries
        ) {
            this.title = title;
            this.size = size;
            this.fillerEnabled = fillerEnabled;
            this.fillerItem = fillerItem;
            this.backButton = backButton;
            this.entries = entries;
        }
    }

    private record BackButton(int slot, ItemStack item) { }

    private record MenuEntry(
            ItemStack item,
            MenuDefinition submenu,
            String command,
            Map<ClickActionSlot, ClickActionType> actions
    ) { }

    private static final class PomocHolder implements InventoryHolder {
        private final MenuDefinition menu;
        private Inventory inventory;

        private PomocHolder(MenuDefinition menu) {
            this.menu = menu;
        }

        private void setInventory(Inventory inventory) {
            this.inventory = inventory;
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }
}
