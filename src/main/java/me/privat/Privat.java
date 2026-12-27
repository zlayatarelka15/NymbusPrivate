package me.privat;

import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.BlockState;
import org.bukkit.block.data.Directional;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.*;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.player.*;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.io.IOException;
import java.util.*;

/** Приваты блоками: квадрат вокруг блока на всю высоту мира. */
public final class Privat extends JavaPlugin implements Listener {

    private static final class Claim {
        String world;
        int x, y, z, radius;
        UUID owner;
        final Set<UUID> members = new HashSet<>();
    }

    private File file;
    private final List<Claim> claims = new ArrayList<>();

    @Override
    public void onEnable() {
        saveDefaultConfig();
        file = new File(getDataFolder(), "claims.yml");
        load();
        getServer().getPluginManager().registerEvents(this, this);
    }

    // ---------- поиск и проверки ----------

    private Claim at(Block b) {
        for (Claim c : claims) {
            if (c.world.equals(b.getWorld().getName())
                    && Math.abs(b.getX() - c.x) <= c.radius
                    && Math.abs(b.getZ() - c.z) <= c.radius) return c;
        }
        return null;
    }

    private boolean isCenter(Block b) {
        Claim c = at(b);
        return c != null && c.x == b.getX() && c.y == b.getY() && c.z == b.getZ();
    }

    private boolean allowed(Player p, Block b) {
        Claim c = at(b);
        return c == null || p.hasPermission("privat.admin")
                || c.owner.equals(p.getUniqueId()) || c.members.contains(p.getUniqueId());
    }

    private boolean deny(Player p, Block b) {
        if (allowed(p, b)) return false;
        p.sendMessage("§cЭто чужой приват");
        return true;
    }

    /** true, если действие из from затрагивает чужую для него территорию to. */
    private boolean crosses(Block from, Block to) {
        Claim c = at(to);
        return c != null && c != at(from);
    }

    // ---------- установка и снятие ----------

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        Player p = e.getPlayer();
        Block b = e.getBlockPlaced();
        if (deny(p, b)) {
            e.setCancelled(true);
            return;
        }
        if (e instanceof BlockMultiPlaceEvent multi) {
            for (BlockState state : multi.getReplacedBlockStates()) {
                if (deny(p, state.getBlock())) {
                    e.setCancelled(true);
                    return;
                }
            }
        }

        int radius = getConfig().getInt("blocks." + b.getType().name(), 0);
        // Shift или блок внутри своего привата = обычный блок
        if (radius <= 0 || p.isSneaking() || at(b) != null) return;

        for (Claim c : claims) {
            if (c.world.equals(b.getWorld().getName())
                    && Math.abs(b.getX() - c.x) <= c.radius + radius
                    && Math.abs(b.getZ() - c.z) <= c.radius + radius) {
                p.sendMessage("§cРядом уже есть приват. Отойди дальше или ставь с Shift");
                e.setCancelled(true);
                return;
            }
        }
        long owned = claims.stream().filter(c -> c.owner.equals(p.getUniqueId())).count();
        if (owned >= getConfig().getInt("max-per-player", 3)) {
            p.sendMessage("§cЛимит приватов. Чтобы поставить просто блок, зажми Shift");
            e.setCancelled(true);
            return;
        }

        Claim c = new Claim();
        c.world = b.getWorld().getName();
        c.x = b.getX();
        c.y = b.getY();
        c.z = b.getZ();
        c.radius = radius;
        c.owner = p.getUniqueId();
        claims.add(c);
        save();
        int size = radius * 2 + 1;
        p.sendMessage("§aПриват " + size + "x" + size + " создан");
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        Block b = e.getBlock();
        if (deny(p, b)) {
            e.setCancelled(true);
            return;
        }
        if (isCenter(b)) {
            // Блок привата снимается только прицельно: бур и похожие плагины его не заденут
            if (!b.equals(p.getTargetBlockExact(6))) {
                e.setCancelled(true);
                return;
            }
            Claim c = at(b);
            if (!c.owner.equals(p.getUniqueId()) && !p.hasPermission("privat.admin")) {
                p.sendMessage("§cСнять приват может только владелец");
                e.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBroken(BlockBreakEvent e) {
        if (!isCenter(e.getBlock())) return;
        claims.remove(at(e.getBlock()));
        save();
        e.getPlayer().sendMessage("§eПриват снят");
    }

    // ---------- защита от игроков ----------

    @EventHandler(priority = EventPriority.LOW)
    public void onInteract(PlayerInteractEvent e) {
        Block b = e.getClickedBlock();
        if (b == null || e.getAction() == Action.LEFT_CLICK_BLOCK || allowed(e.getPlayer(), b)) return;
        e.setCancelled(true);
        if (e.getAction() != Action.PHYSICAL) e.getPlayer().sendMessage("§cЭто чужой приват");
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent e) {
        if (deny(e.getPlayer(), e.getBlock())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent e) {
        if (deny(e.getPlayer(), e.getBlock())) e.setCancelled(true);
    }

    private boolean protectedEntity(Entity entity) {
        return entity instanceof Hanging || entity instanceof ArmorStand
                || entity instanceof Animals || entity instanceof AbstractVillager;
    }

    @EventHandler(ignoreCancelled = true)
    public void onUseEntity(PlayerInteractEntityEvent e) {
        Entity target = e.getRightClicked();
        if (protectedEntity(target) && deny(e.getPlayer(), target.getLocation().getBlock())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onArmorStand(PlayerArmorStandManipulateEvent e) {
        if (deny(e.getPlayer(), e.getRightClicked().getLocation().getBlock())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDamage(EntityDamageByEntityEvent e) {
        if (!protectedEntity(e.getEntity())) return;
        Entity damager = e.getDamager();
        if (damager instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) {
            damager = shooter;
        }
        if (damager instanceof Player p && deny(p, e.getEntity().getLocation().getBlock())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onHangingBreak(HangingBreakByEntityEvent e) {
        Block b = e.getEntity().getLocation().getBlock();
        Entity remover = e.getRemover();
        if (remover instanceof Projectile projectile && projectile.getShooter() instanceof Player shooter) {
            remover = shooter;
        }
        if (remover instanceof Player p) {
            if (deny(p, b)) e.setCancelled(true);
        } else if (at(b) != null) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHangingPlace(HangingPlaceEvent e) {
        if (e.getPlayer() != null && deny(e.getPlayer(), e.getEntity().getLocation().getBlock())) e.setCancelled(true);
    }

    // ---------- защита от взрывов, поршней, жидкостей и огня ----------

    @EventHandler(ignoreCancelled = true)
    public void onEntityExplode(EntityExplodeEvent e) {
        e.blockList().removeIf(b -> at(b) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        e.blockList().removeIf(b -> at(b) != null);
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityChange(EntityChangeBlockEvent e) {
        Entity entity = e.getEntity();
        if (entity instanceof Player || entity instanceof FallingBlock || entity instanceof Villager) return;
        if (at(e.getBlock()) != null) e.setCancelled(true);
    }

    private boolean pistonBlocked(Block piston, List<Block> moved, BlockFace direction) {
        if (crosses(piston, piston.getRelative(direction))) return true;
        for (Block b : moved) {
            if (isCenter(b) || crosses(piston, b)
                    || crosses(piston, b.getRelative(direction))
                    || crosses(piston, b.getRelative(direction.getOppositeFace()))) return true;
        }
        return false;
    }

    @EventHandler(ignoreCancelled = true)
    public void onExtend(BlockPistonExtendEvent e) {
        if (pistonBlocked(e.getBlock(), e.getBlocks(), e.getDirection())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onRetract(BlockPistonRetractEvent e) {
        if (pistonBlocked(e.getBlock(), e.getBlocks(), e.getDirection())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onFlow(BlockFromToEvent e) {
        if (crosses(e.getBlock(), e.getToBlock())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDispense(BlockDispenseEvent e) {
        if (e.getBlock().getBlockData() instanceof Directional d
                && crosses(e.getBlock(), e.getBlock().getRelative(d.getFacing()))) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onHopper(InventoryMoveItemEvent e) {
        var from = e.getSource().getLocation();
        var to = e.getDestination().getLocation();
        if (from == null || to == null) return;
        if (crosses(to.getBlock(), from.getBlock())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        if (at(e.getBlock()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent e) {
        if (e.getPlayer() == null && at(e.getBlock()) != null) e.setCancelled(true);
    }

    // ---------- команда /privat ----------

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player p) || args.length == 0) return false;
        Claim c = at(p.getLocation().getBlock());
        if (c == null) {
            p.sendMessage("Встань внутри привата");
            return true;
        }
        if (args[0].equalsIgnoreCase("info")) {
            List<String> names = c.members.stream().map(this::name).toList();
            p.sendMessage("Владелец: " + name(c.owner) + ", участники: "
                    + (names.isEmpty() ? "нет" : String.join(", ", names)));
            return true;
        }
        boolean add = args[0].equalsIgnoreCase("add");
        if ((!add && !args[0].equalsIgnoreCase("remove")) || args.length < 2) return false;
        if (!c.owner.equals(p.getUniqueId()) && !p.hasPermission("privat.admin")) {
            p.sendMessage("§cТы не владелец этого привата");
            return true;
        }
        OfflinePlayer target = getServer().getOfflinePlayerIfCached(args[1]);
        if (target == null) {
            p.sendMessage("Этот игрок ещё не заходил на сервер");
            return true;
        }
        if (add) c.members.add(target.getUniqueId());
        else c.members.remove(target.getUniqueId());
        save();
        p.sendMessage(add ? "§aИгрок добавлен" : "§eИгрок удалён");
        return true;
    }

    private String name(UUID id) {
        String name = getServer().getOfflinePlayer(id).getName();
        return name == null ? "?" : name;
    }

    // ---------- сохранение ----------

    private void load() {
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        for (String key : yaml.getKeys(false)) {
            ConfigurationSection s = yaml.getConfigurationSection(key);
            if (s == null) continue;
            Claim c = new Claim();
            c.world = s.getString("world");
            c.x = s.getInt("x");
            c.y = s.getInt("y");
            c.z = s.getInt("z");
            c.radius = s.getInt("radius");
            c.owner = UUID.fromString(s.getString("owner"));
            for (String member : s.getStringList("members")) c.members.add(UUID.fromString(member));
            claims.add(c);
        }
    }

    private void save() {
        YamlConfiguration yaml = new YamlConfiguration();
        for (int i = 0; i < claims.size(); i++) {
            Claim c = claims.get(i);
            ConfigurationSection s = yaml.createSection("claim" + i);
            s.set("world", c.world);
            s.set("x", c.x);
            s.set("y", c.y);
            s.set("z", c.z);
            s.set("radius", c.radius);
            s.set("owner", c.owner.toString());
            s.set("members", c.members.stream().map(UUID::toString).toList());
        }
        try {
            yaml.save(file);
        } catch (IOException ex) {
            getLogger().severe("Не удалось сохранить приваты: " + ex.getMessage());
        }
    }
}
