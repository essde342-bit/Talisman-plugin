package ru.essde.hazmatsuit;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

public final class HazmatSuitPlugin extends JavaPlugin implements Listener, CommandExecutor, TabCompleter {
    private NamespacedKey hazmatKey;
    private NamespacedKey rustWeaponKey;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        hazmatKey = new NamespacedKey(this, "hazmat_suit");
        // RustWeapons stores its weapon marker under the rustweapons namespace.
        rustWeaponKey = new NamespacedKey("rustweapons", "weapon_id");
        Bukkit.getPluginManager().registerEvents(this, this);
        if (getCommand("hazmat") != null) {
            getCommand("hazmat").setExecutor(this);
            getCommand("hazmat").setTabCompleter(this);
        }
        getLogger().info("HazmatSuit enabled for Paper 1.21.4.");
    }

    public ItemStack createHazmatSuit() {
        ItemStack item = new ItemStack(Material.LEATHER_CHESTPLATE);
        ItemMeta meta = item.getItemMeta();
        meta.displayName(Component.text("Антирадиационный костюм", NamedTextColor.GOLD)
                .decoration(TextDecoration.ITALIC, false));
        meta.lore(List.of(
                Component.text("ХАЗМАТ", NamedTextColor.YELLOW).decoration(TextDecoration.ITALIC, false),
                Component.text("Снижает урон от огнестрела на 30%", NamedTextColor.GRAY).decoration(TextDecoration.ITALIC, false),
                Component.text("Защита от радиации: предусмотрена", NamedTextColor.GREEN).decoration(TextDecoration.ITALIC, false),
                Component.text("Надень в слот нагрудника", NamedTextColor.DARK_GRAY).decoration(TextDecoration.ITALIC, false)
        ));
        meta.setItemModel(new NamespacedKey("rustweapons", "hazmat"));
        meta.setUnbreakable(true);
        meta.getPersistentDataContainer().set(hazmatKey, PersistentDataType.BYTE, (byte) 1);
        item.setItemMeta(meta);
        return item;
    }

    public boolean isWearingHazmat(Player player) {
        ItemStack chest = player.getInventory().getChestplate();
        if (chest == null || chest.getType() != Material.LEATHER_CHESTPLATE || !chest.hasItemMeta()) return false;
        Byte marker = chest.getItemMeta().getPersistentDataContainer().get(hazmatKey, PersistentDataType.BYTE);
        return marker != null && marker == (byte) 1;
    }

    /**
     * API for a future radiation plugin. The current suit grants full radiation protection.
     * This method only calculates the protected amount; it does not apply damage itself.
     */
    public double getRadiationDamageAfterProtection(Player player, double incomingDamage) {
        if (incomingDamage <= 0) return incomingDamage;
        return isWearingHazmat(player) ? 0.0 : incomingDamage;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onWeaponDamage(EntityDamageByEntityEvent event) {
        if (!(event.getEntity() instanceof Player victim) || !isWearingHazmat(victim)) return;
        if (!(event.getDamager() instanceof Player attacker)) return;

        ItemStack weapon = attacker.getInventory().getItemInMainHand();
        if (weapon == null || !weapon.hasItemMeta()) return;
        String weaponId = weapon.getItemMeta().getPersistentDataContainer()
                .get(rustWeaponKey, PersistentDataType.STRING);
        if (weaponId == null || weaponId.isBlank()) return;

        event.setDamage(event.getDamage() * (1.0 - getConfig().getDouble("protection.firearm-damage-reduction", 0.30)));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0 || !args[0].equalsIgnoreCase("give") || args.length < 2) {
            sender.sendMessage(Component.text("Использование: /hazmat give <игрок> [количество]", NamedTextColor.YELLOW));
            return true;
        }
        if (!sender.hasPermission("hazmatsuit.admin")) {
            sender.sendMessage(Component.text("Недостаточно прав.", NamedTextColor.RED));
            return true;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        int amount = 1;
        if (args.length >= 3) {
            try { amount = Integer.parseInt(args[2]); }
            catch (NumberFormatException ignored) { amount = -1; }
        }
        if (target == null || amount < 1 || amount > 64) {
            sender.sendMessage(Component.text("Игрок не найден или количество должно быть от 1 до 64.", NamedTextColor.RED));
            return true;
        }
        ItemStack suit = createHazmatSuit();
        suit.setAmount(amount);
        var leftovers = target.getInventory().addItem(suit);
        leftovers.values().forEach(item -> target.getWorld().dropItemNaturally(target.getLocation(), item));
        sender.sendMessage(Component.text("Выдан хазмат игроку " + target.getName() + ".", NamedTextColor.GREEN));
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) return List.of("give");
        if (args.length == 2 && args[0].equalsIgnoreCase("give")) {
            String prefix = args[1].toLowerCase();
            return Bukkit.getOnlinePlayers().stream().map(Player::getName)
                    .filter(name -> name.toLowerCase().startsWith(prefix)).toList();
        }
        return List.of();
    }
}
