package pl.sula008.pCore;

import org.bukkit.ChatColor;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import java.util.Arrays;
import java.util.HashMap;
import java.util.UUID;

public class RatatajHandler implements Listener {

    private final pCore core;
    private static NamespacedKey ratatajKey;
    private final HashMap<UUID, Long> cooldowns = new HashMap<>();
    private final int COOLDOWN_TIME = 3; // sekundy

    public RatatajHandler(pCore core) {
        this.core = core;
        ratatajKey = new NamespacedKey(core, "ratataj_item");
    }

    // Statyczna metoda do tworzenia przedmiotu używana w LvlManager
    public static ItemStack getRatataj() {
        ItemStack item = new ItemStack(Material.BLAZE_ROD);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            meta.setDisplayName(ChatColor.translateAlternateColorCodes('&', "&6&lRatataj"));
            meta.setLore(Arrays.asList(
                    ChatColor.translateAlternateColorCodes('&', "&7Specjalna rozdzka"),
                    ChatColor.translateAlternateColorCodes('&', "&eWystrzeliwuje TNT!")
            ));

            // Unikalny tag NBT
            meta.getPersistentDataContainer().set(ratatajKey, PersistentDataType.BYTE, (byte) 1);
            item.setItemMeta(meta);
        }
        return item;
    }

    @EventHandler
    public void onRatatajUse(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        ItemStack item = player.getInventory().getItemInMainHand();

        // Podstawowe sprawdzenie przedmiotu
        if ((event.getAction() == Action.RIGHT_CLICK_AIR || event.getAction() == Action.RIGHT_CLICK_BLOCK)
                && item.getType() == Material.BLAZE_ROD) {

            if (item.hasItemMeta() && item.getItemMeta().getPersistentDataContainer().has(ratatajKey, PersistentDataType.BYTE)) {

                // Sprawdzenie czy gracz jest adminem/OP lub w trybie Creative (Nielimitowane TNT)
                boolean hasInfiniteTNT = player.isOp() || player.hasPermission("pcore.admin") || player.getGameMode() == GameMode.CREATIVE;

                // 1. Sprawdzenie TNT (tylko dla zwykłych graczy)
                if (!hasInfiniteTNT && !player.getInventory().contains(Material.TNT)) {
                    player.sendMessage(ChatColor.RED + "Nie masz TNT w ekwipunku, aby wystrzelic!");
                    return;
                }

                // 2. System Cooldown
                if (cooldowns.containsKey(player.getUniqueId())) {
                    long secondsLeft = (cooldowns.get(player.getUniqueId()) / 1000) + COOLDOWN_TIME - (System.currentTimeMillis() / 1000);
                    if (secondsLeft > 0 && !hasInfiniteTNT) { // Admini mogą omijać cooldown, jeśli chcesz (opcjonalnie)
                        player.sendMessage(ChatColor.RED + "Musisz odczekac " + secondsLeft + "s!");
                        return;
                    }
                }

                // 3. Usuwanie TNT (tylko dla zwykłych graczy)
                if (!hasInfiniteTNT) {
                    player.getInventory().removeItem(new ItemStack(Material.TNT, 1));
                }

                // 4. Logika wystrzału
                cooldowns.put(player.getUniqueId(), System.currentTimeMillis());

                TNTPrimed tnt = player.getWorld().spawn(player.getEyeLocation(), TNTPrimed.class);
                tnt.setVelocity(player.getLocation().getDirection().multiply(1.8));
                tnt.setFuseTicks(40); // 2 sekundy do wybuchu
                tnt.setSource(player);

                player.getWorld().playSound(player.getLocation(), Sound.ENTITY_GHAST_SHOOT, 1.0f, 1.0f);
                event.setCancelled(true);
            }
        }
    }
}