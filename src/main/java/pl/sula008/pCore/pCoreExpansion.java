package pl.sula008.pCore;

import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.ChatColor;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

public class pCoreExpansion extends PlaceholderExpansion {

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
        return "1.2"; // Zaktualizowano wersję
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

        // POPRAWKA OBLICZEŃ: XP na obecnym poziomie
        // Musimy odjąć XP wymagane na poprzednie poziomy od sumy całkowitej
        double totalXpNeededForCurrentLevel = 0;
        for (int i = 1; i < data.lvl; i++) {
            totalXpNeededForCurrentLevel += calculateExtoForLevel(i);
        }

        double currentProgressXp = Math.max(0, data.xp - totalXpNeededForCurrentLevel);
        double progressPercent = Math.min(100, (currentProgressXp / data.exto) * 100);

        switch (params.toLowerCase()) {
            case "lvl":
                return String.valueOf(data.lvl);
            case "xp":
                return String.format("%.1f", data.xp);
            case "exto":
                return String.format("%.1f", data.exto);
            case "percent":
                return String.format("%d", (int)progressPercent);
            case "progressbar":
                return getProgressBar(progressPercent);
            case "gender_symbol":
                return data.isFemale ? "♀" : "♂";
            case "gender_color":
                return data.isFemale ? "&d" : "&b";
            default:
                return null;
        }
    }

    // Musimy powtórzyć tę logikę tutaj, aby procenty w PAPI pokrywały się z /lvl
    private double calculateExtoForLevel(int l) {
        return ((l / 4.0) + 75.0 * Math.pow(2, l / 7.0)) * 0.5;
    }

    private String getProgressBar(double percent) {
        int totalBars = 10;
        int completedBars = (int) (percent / 10);
        if (completedBars > totalBars) completedBars = totalBars;

        StringBuilder bar = new StringBuilder("&8["); // Szary nawias

        // Zielone kreski postępu
        bar.append("&a");
        for (int i = 0; i < completedBars; i++) {
            bar.append("|");
        }

        // Szare kreski (puste) - zamień &c (czerwony) na &7 (jasnoszary) dla lepszego wyglądu
        bar.append("&7");
        for (int i = 0; i < (totalBars - completedBars); i++) {
            bar.append("|");
        }

        bar.append("&8]"); // Szary nawias
        return ChatColor.translateAlternateColorCodes('&', bar.toString());
    }
}