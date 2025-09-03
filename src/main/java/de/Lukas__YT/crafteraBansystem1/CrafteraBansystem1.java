package de.Lukas__YT.crafteraBansystem1;

import org.bukkit.BanEntry;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerLoginEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

public class CrafteraBansystem1 extends JavaPlugin implements Listener {

    private File banFile;
    private Map<String, BanData> customBans;
    private File messagesFile;
    private FileConfiguration messagesConfig;
    private String lastMessagesChecksum;

    @Override
    public void onEnable() {
        Bukkit.getPluginManager().registerEvents(this, this);
        getLogger().info("CrafteraBansystem1 erfolgreich aktiviert.");

        if (!getDataFolder().exists()) getDataFolder().mkdirs();

        banFile = new File(getDataFolder(), "bans.dat");
        messagesFile = new File(getDataFolder(), "messages.yml");

        saveDefaultMessages();
        loadMessages();

        customBans = new HashMap<>();
        loadBans();
        syncWithServerBanList();
    }

    @Override
    public void onDisable() {
        saveBans();
    }

    private void saveDefaultMessages() {
        if (!messagesFile.exists()) saveResource("messages.yml", false);
    }

    private void loadMessages() {
        messagesConfig = YamlConfiguration.loadConfiguration(messagesFile);
        lastMessagesChecksum = calculateChecksum(messagesFile);
    }

    private String calculateChecksum(File file) {
        try (BufferedReader reader = new BufferedReader(new FileReader(file))) {
            return Integer.toString(reader.lines().mapToInt(String::hashCode).sum());
        } catch (IOException e) {
            return "";
        }
    }

    private String getMessage(String key, String def) {
        String message = messagesConfig.getString(key, def);
        return ChatColor.translateAlternateColorCodes('&', message);
    }

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        String name = cmd.getName().toLowerCase();
        switch (name) {
            case "ban": return handleBan(sender, args);
            case "unban": return handleUnban(sender, args);
            case "kick": return handleKick(sender, args);
            case "bansystem": return handleBansystemReload(sender, args);
            default: return false;
        }
    }

    private boolean handleBansystemReload(CommandSender sender, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("reload")) {
            String newChecksum = calculateChecksum(messagesFile);
            if (!newChecksum.equals(lastMessagesChecksum)) {
                loadMessages();
                sender.sendMessage(getMessage("reload-message", "Nachrichten wurden neu geladen."));
            } else {
                sender.sendMessage(getMessage("reload-nochange-message", "Keine Änderungen festgestellt."));
            }
            return true;
        }
        return false;
    }

    private boolean handleBan(CommandSender sender, String[] args) {
        if (args.length < 3) {
            sender.sendMessage("/ban <Spieler> <Zeit> <Grund>");
            return true;
        }

        String targetName = args[0];
        String timeArg = args[1];
        String reason = String.join(" ", Arrays.copyOfRange(args, 2, args.length));

        Date expires = null;
        String durationStr;

        if (!timeArg.equalsIgnoreCase("permanent")) {
            try {
                long millis = parseTimeArgument(timeArg);
                expires = new Date(System.currentTimeMillis() + millis);
                durationStr = formatReadableDuration(timeArg);
            } catch (Exception e) {
                sender.sendMessage(getMessage("invalid-time-message", "Ungültige Zeitangabe."));
                return true;
            }
        } else {
            durationStr = "Permanent";
        }

        customBans.put(targetName, new BanData(targetName, reason, sender.getName(), expires));
        saveBans();

        Bukkit.getBanList(org.bukkit.BanList.Type.NAME).addBan(targetName, reason, expires, sender.getName());

        Player target = Bukkit.getPlayerExact(targetName);
        if (target != null && target.isOnline()) {
            target.kickPlayer(getFormattedMessage("ban-message", reason, sender.getName(), durationStr));
        }

        sender.sendMessage(getMessage("ban-success-message", "Spieler %player% wurde gebannt.").replace("%player%", targetName));
        return true;
    }

    private boolean handleUnban(CommandSender sender, String[] args) {
        if (args.length == 0) return false;
        String targetName = args[0];

        if (!Bukkit.getBanList(org.bukkit.BanList.Type.NAME).isBanned(targetName)) {
            sender.sendMessage(getMessage("not-banned-message", "%player% ist nicht gebannt.").replace("%player%", targetName));
            return true;
        }

        customBans.remove(targetName);
        saveBans();
        Bukkit.getBanList(org.bukkit.BanList.Type.NAME).pardon(targetName);

        sender.sendMessage(getMessage("unban-message", "%player% wurde entbannt.").replace("%player%", targetName));
        return true;
    }

    private boolean handleKick(CommandSender sender, String[] args) {
        if (args.length < 2) return false;
        String targetName = args[0];
        String reason = String.join(" ", Arrays.copyOfRange(args, 1, args.length));
        Player target = Bukkit.getPlayerExact(targetName);

        if (target != null && target.isOnline()) {
            target.kickPlayer(getFormattedMessage("kick-message", reason, sender.getName(), "-"));
            sender.sendMessage(getMessage("kick-success-message", "%player% wurde gekickt.").replace("%player%", targetName));
        } else {
            sender.sendMessage(getMessage("player-not-online-message", "%player% ist nicht online.").replace("%player%", targetName));
        }
        return true;
    }

    @EventHandler
    public void onPlayerLogin(PlayerLoginEvent event) {
        BanEntry entry = Bukkit.getBanList(org.bukkit.BanList.Type.NAME).getBanEntry(event.getPlayer().getName());
        if (entry != null) {
            String reason = entry.getReason();
            String source = entry.getSource();
            Date expires = entry.getExpiration();
            String durationStr = (expires == null) ? "Permanent" : new SimpleDateFormat("dd.MM.yyyy HH:mm").format(expires);
            String msg = getFormattedMessage("ban-message", reason, source, durationStr);
            event.disallow(PlayerLoginEvent.Result.KICK_BANNED, msg);
        }
    }

    private String getFormattedMessage(String key, String reason, String source, String duration) {
        String raw = getMessage(key, "");
        return raw.replace("%reason%", reason)
                .replace("%source%", source)
                .replace("%duration%", duration)
                .replace("discord.gg/", "§nhttps://discord.gg/");
    }

    private long parseTimeArgument(String input) {
        input = input.toLowerCase();
        String numberPart = input.replaceAll("[^0-9]", "");
        String unit = input.replaceAll("[0-9]", "");

        long value = Long.parseLong(numberPart);
        switch (unit) {
            case "s": return value * 1000L;
            case "m": return value * 60 * 1000L;
            case "h": return value * 60 * 60 * 1000L;
            case "d": return value * 24 * 60 * 60 * 1000L;
            case "mo": return value * 30L * 24 * 60 * 60 * 1000L;
            case "y": return value * 365L * 24 * 60 * 60 * 1000L;
            default: throw new IllegalArgumentException("Ungültige Zeiteinheit: " + unit);
        }
    }

    private String formatReadableDuration(String input) {
        input = input.toLowerCase();
        String numberPart = input.replaceAll("[^0-9]", "");
        String unit = input.replaceAll("[0-9]", "");

        int value = Integer.parseInt(numberPart);
        switch (unit) {
            case "s": return value + " Sekunde" + (value == 1 ? "" : "n");
            case "m": return value + " Minute" + (value == 1 ? "" : "n");
            case "h": return value + " Stunde" + (value == 1 ? "" : "n");
            case "d": return value + " Tag" + (value == 1 ? "" : "e");
            case "mo": return value + " Monat" + (value == 1 ? "" : "e");
            case "y": return value + " Jahr" + (value == 1 ? "" : "e");
            default: return input;
        }
    }

    private void saveBans() {
        try (ObjectOutputStream oos = new ObjectOutputStream(new FileOutputStream(banFile))) {
            oos.writeObject(customBans);
        } catch (IOException e) {
            getLogger().severe("Fehler beim Speichern der Bans: " + e.getMessage());
        }
    }

    @SuppressWarnings("unchecked")
    private void loadBans() {
        if (!banFile.exists()) return;
        try (ObjectInputStream ois = new ObjectInputStream(new FileInputStream(banFile))) {
            customBans = (Map<String, BanData>) ois.readObject();
        } catch (IOException | ClassNotFoundException e) {
            getLogger().severe("Fehler beim Laden der Bans: " + e.getMessage());
        }
    }

    private void syncWithServerBanList() {
        for (BanData ban : new HashMap<>(customBans).values()) {
            if (ban.expiration != null && ban.expiration.before(new Date())) {
                customBans.remove(ban.target);
                continue;
            }
            Bukkit.getBanList(org.bukkit.BanList.Type.NAME).addBan(ban.target, ban.reason, ban.expiration, ban.source);
        }
        saveBans();
    }

    private static class BanData implements Serializable {
        private static final long serialVersionUID = 1L;
        String target;
        String reason;
        String source;
        Date expiration;

        BanData(String target, String reason, String source, Date expiration) {
            this.target = target;
            this.reason = reason;
            this.source = source;
            this.expiration = expiration;
        }
    }
}
