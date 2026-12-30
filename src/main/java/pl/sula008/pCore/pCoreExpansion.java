package pl.sula008.pCore;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.ChatColor;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

public class pCoreExpansion extends PlaceholderExpansion {

    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm");

    private final pCore core;

    public pCoreExpansion(pCore core) {
        this.core = core;
    }

    @Override
    public @NotNull String getIdentifier() {
        return "pcore";
    }

    @Override
    public @NotNull String getAuthor() {
        return "sula008";
    }

    @Override
    public @NotNull String getVersion() {
        return "1.4";
    }

    @Override
    public boolean persist() {
        return true;
    }

    @Override
    public String onPlaceholderRequest(Player p, @NotNull String params) {
        if (p == null) return "";

        pCore.PlayerData data = core.getCache().get(p.getUniqueId());
        if (data == null) return "0";

        double totalXpNeededForCurrentLevel = 0;
        for (int i = 1; i < data.lvl; i++) {
            totalXpNeededForCurrentLevel += calculateExtoForLevel(i);
        }

        double currentProgressXp = Math.max(0, data.xp - totalXpNeededForCurrentLevel);
        double progressPercent = (data.exto > 0)
                ? Math.min(100.0, (currentProgressXp / data.exto) * 100.0)
                : 0.0;

        switch (params.toLowerCase(Locale.ROOT)) {
            case "lvl":
                return String.valueOf(data.lvl);
            case "xp":
                return String.format(Locale.US, "%.1f", data.xp);
            case "prog":
                return String.format(Locale.US, "%.1f", currentProgressXp);
            case "exto":
                return String.format(Locale.US, "%.1f", data.exto);
            case "perc":
            case "percent":
                return String.format(Locale.US, "%d", (int) progressPercent);
            case "progressbar":
                return getProgressBar(progressPercent);
            case "time":
                return LocalTime.now().format(TIME_FORMATTER);
            case "gender_symbol":
                return data.isFemale ? "♀" : "♂";
            case "gender_color":
                return data.isFemale ? "&d" : "&b";
            default:
                return null;
        }
    }

    private double calculateExtoForLevel(int l) {
        return ((l / 4.0) + 75.0 * Math.pow(2, l / 7.0)) * 0.5;
    }

    private String getProgressBar(double percent) {
        FileConfiguration cfg = (core.getLvlManager() != null && core.getLvlManager().getLvlConfig() != null)
                ? core.getLvlManager().getLvlConfig()
                : core.getConfig();

        int totalBars = cfg.getInt("settings.progress-bar.length", 16);
        totalBars = Math.max(1, Math.min(40, totalBars));

        String symbol = cfg.getString("settings.progress-bar.symbol", "|");
        if (symbol == null || symbol.isEmpty()) {
            symbol = "|";
        }

        String filledColor = cfg.getString("settings.progress-bar.filled-color", "&a");
        String emptyColor = cfg.getString("settings.progress-bar.empty-color", "&7");
        String bracketColor = cfg.getString("settings.progress-bar.bracket-color", "&8");

        double clampedPercent = Math.max(0.0, Math.min(100.0, percent));
        int completedBars = (int) Math.round((clampedPercent / 100.0) * totalBars);

        StringBuilder bar = new StringBuilder()
                .append(bracketColor).append("[")
                .append(filledColor);

        for (int i = 0; i < completedBars; i++) {
            bar.append(symbol);
        }

        bar.append(emptyColor);
        for (int i = 0; i < (totalBars - completedBars); i++) {
            bar.append(symbol);
        }

        bar.append(bracketColor).append("]");
        return ChatColor.translateAlternateColorCodes('&', bar.toString());
    }
}
