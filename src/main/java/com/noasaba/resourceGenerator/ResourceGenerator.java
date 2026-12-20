package com.noasaba.resourceGenerator;

import org.mvplugins.multiverse.core.MultiverseCore;
import org.mvplugins.multiverse.core.MultiverseCoreApi;
import org.mvplugins.multiverse.core.world.WorldManager;
import org.mvplugins.multiverse.core.world.options.CreateWorldOptions;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameRule;
import org.bukkit.Registry;
import org.bukkit.PortalType;
import org.mvplugins.multiverse.netherportals.MultiverseNetherPortals;
import java.nio.file.*;
import java.io.IOException;
import java.util.ArrayList;
import java.util.logging.Level;
import org.bukkit.World;
import org.bukkit.WorldType;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.util.List;
import java.util.Locale;

public final class ResourceGenerator extends JavaPlugin {

    // プラグインが想定する config.yml の最新バージョン
    private static final int CURRENT_CONFIG_VERSION = 9;

    private WorldManager worldManager;

    @Override
    public void onEnable() {
        // 1) config.yml が存在しなければ初期生成
        saveDefaultConfig();

        // 2) バージョンチェックして、古ければバックアップ + 新しい config.yml を再生成
        checkConfigVersionAndUpdate();

        // 3) Multiverse-Core, NethePortals の確認
        if (getServer().getPluginManager().getPlugin("Multiverse-Core") instanceof MultiverseCore) {
            worldManager = MultiverseCoreApi.get().getWorldManager();
        } else {
            getLogger().severe("Multiverse-Core が見つからないため、ワールド作成機能を使用できません。");
        }

        if (getServer().getPluginManager().getPlugin("Multiverse-NetherPortals") == null) {
            getLogger().severe("Multiverse-NetherPortals が見つからないため、ポータルリンク機能を使用できません。");
        }

        getLogger().info("ResourceGenerator が有効になりました。");
    }

    /**
     * config.yml のバージョンをチェックし、古かったらバックアップ＆再生成する
     */
    private void checkConfigVersionAndUpdate() {
        // configファイルの場所
        File configFile = new File(getDataFolder(), "config.yml");
        if (!configFile.exists()) {
            // まだ存在しないなら、saveDefaultConfig() で生成されたはずなので何もしない
            return;
        }

        // ローカルの config を一時読み込み
        FileConfiguration localConfig = YamlConfiguration.loadConfiguration(configFile);
        int fileVersion = localConfig.getInt("configVersion", 0);

        // 比較
        if (fileVersion < CURRENT_CONFIG_VERSION) {
            // バージョンが古い → バックアップ
            File backupFile = nextAvailableBackupFile(fileVersion);
            boolean renameOk = configFile.renameTo(backupFile);
            if (renameOk) {
                getLogger().warning("旧バージョン(" + fileVersion + ") の config.yml をバックアップしました: " + backupFile.getName());
            } else {
                getLogger().warning("旧config.yml のバックアップに失敗しました。");
                return;
            }

            // リソースから新しい config.yml を再生成
            saveResource("config.yml", false);
            getLogger().info("新バージョン(" + CURRENT_CONFIG_VERSION + ")の config.yml を再生成しました。");
        }
    }

    private File nextAvailableBackupFile(int fileVersion) {
        String baseName = "config_old_ver" + fileVersion;
        File backupFile = new File(getDataFolder(), baseName + ".yml");
        int suffix = 1;
        while (backupFile.exists()) {
            backupFile = new File(getDataFolder(), baseName + "_" + suffix + ".yml");
            suffix++;
        }
        return backupFile;
    }

    @Override
    public void onDisable() {
        getLogger().info("ResourceGenerator が無効になりました。");
    }

    /**
     * /resource create [-s <seed>] コマンドの処理
     */
    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (!(sender instanceof Player)) {
            sender.sendMessage("このコマンドはプレイヤーのみ使用できます。");
            return true;
        }
        Player player = (Player) sender;

        // パーミッションチェック
        if (!player.hasPermission("resourcegenerator.admin")) {
            player.sendMessage("権限がありません。");
            return true;
        }

        // サブコマンドが "create" かどうか
        if (args.length < 1 || !args[0].equalsIgnoreCase("create")) {
            player.sendMessage("使用方法: /resource create [-s <seed>]");
            return true;
        }

        // /resource create -s <seed> の引数チェック
        Long seed = null;
        if (args.length != 1 && args.length != 3) {
            player.sendMessage("使用方法: /resource create [-s <seed>]");
            return true;
        }
        if (args.length == 3) {
            if (!args[1].equalsIgnoreCase("-s")) {
                player.sendMessage("使用方法: /resource create [-s <seed>]");
                return true;
            }
            try {
                seed = Long.parseLong(args[2]);
            } catch (NumberFormatException e) {
                player.sendMessage("シード値は数値で指定してください。例: /resource create -s 123456789");
                return true;
            }
        }

        // configを再ロードし、最新を使う
        reloadConfig();
        FileConfiguration config = getConfig();

        // ワールド作成
        createResourceWorld(player, config, seed);
        return true;
    }

    /**
     * 資源ワールド(オーバーワールド/ネザー/エンド)を作成する。
     * シード値 seed がnullならランダム、指定があればその値に。
     * master & dimension_commands を適用。
     */
    private void createResourceWorld(CommandSender player, FileConfiguration config, Long seedLong) {
        if (worldManager == null) {
            player.sendMessage("Multiverse-Core が見つからないため、ワールドを作成できません。");
            return;
        }

        int previous = config.getInt("last_world_id", 0);
        int id = previous;
        List<String> names;
        do {
            if (id == Integer.MAX_VALUE || id - previous >= 100) {
                player.sendMessage("空き番号がありません。last_world_id を確認してください。");
                return;
            }
            id++;
            names = List.of("re_world_" + id, "re_world_nether_" + id, "re_world_the_end_" + id);
        } while (names.stream().anyMatch(this::occupied));

        List<Runnable> undo = new ArrayList<>();
        try {
            MultiverseNetherPortals portals = (MultiverseNetherPortals)
                    Bukkit.getPluginManager().getPlugin("Multiverse-NetherPortals");
            if (portals == null || !portals.isEnabled()) throw new IllegalStateException("Multiverse-NetherPortals");
            World.Environment[] env = {World.Environment.NORMAL, World.Environment.NETHER, World.Environment.THE_END};
            String[] types = {"overworld", "nether", "end"};
            for (int i = 0; i < names.size(); i++) {
                String name = names.get(i);
                if (occupied(name) || !createWorld(name, env[i], seedLong)) {
                    throw new IllegalStateException("作成失敗: " + name);
                }
                World created = Bukkit.getWorld(name);
                if (created != null && !dimension(name).toAbsolutePath().normalize().equals(created.getWorldFolder().toPath().toAbsolutePath().normalize())) throw new IllegalStateException("Unexpected dimension path: " + name);
                if (created == null) throw new IllegalStateException("未ロード: " + name);
                undo.add(() -> rollbackWorld(name, created));
            }
            for (String name : names) applyMasterCommands(name, config, player);
            for (int i = 0; i < names.size(); i++) {
                applyDimensionCommands(types[i], names.get(i), config, player);
            }
            for (int i = 1; i <= 2; i++) {
                PortalType type = i == 1 ? PortalType.NETHER : PortalType.ENDER;
                link(portals, names.get(0), names.get(i), type, undo);
                link(portals, names.get(i), names.get(0), type, undo);
            }
            config.set("last_world_id", id);
            Path file = getDataFolder().toPath().resolve("config.yml");
            Path temp = Files.createTempFile(file.getParent(), "config-", ".tmp");
            config.save(temp.toFile());
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException | RuntimeException | LinkageError failure) {
            config.set("last_world_id", previous);
            for (int i = undo.size() - 1; i >= 0; i--) {
                try { undo.get(i).run(); }
                catch (RuntimeException | LinkageError problem) { failure.addSuppressed(problem); }
            }
            getLogger().log(Level.SEVERE, "資源ワールド作成中断: " + names, failure);
            player.sendMessage("作成を中断しました。番号は更新していません。ログを確認してください。");
            return;
        }
        player.sendMessage("資源ワールド " + names.get(0) + " を作成しました。 (シード: "
                + (seedLong == null ? "ランダム" : seedLong) + ")");
    }

    private Path dimension(String name) {
        return Bukkit.getWorlds().getFirst().getWorldFolder().toPath()
                .resolveSibling(name);
    }

    private boolean occupied(String name) {
        return worldManager.isWorld(name) || Bukkit.getWorld(name) != null
                || !Files.notExists(dimension(name), LinkOption.NOFOLLOW_LINKS)
                || !Files.notExists(Bukkit.getWorldContainer().toPath().resolve(name), LinkOption.NOFOLLOW_LINKS);
    }

    private void rollbackWorld(String name, World created) {
        if (Bukkit.getWorld(name) != created || !created.getPlayers().isEmpty()
                || !worldManager.removeWorld(name).isSuccess() || Bukkit.getWorld(name) != null) {
            throw new IllegalStateException("安全に解除できません: " + name);
        }
        try {
            Path dir = dimension(name);
            if (!Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing " + dir);
            Path backup = Files.createTempDirectory(getDataFolder().toPath(), "rollback-");
            Files.move(dir, backup.resolve(name), StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException ex) {
            throw new IllegalStateException("退避失敗: " + name, ex);
        }
    }

    private void link(MultiverseNetherPortals portals, String from, String to, PortalType type,
                      List<Runnable> undo) {
        String old = portals.getWorldLink(from, type);
        if (to.equals(old)) return;
        if (old != null) throw new IllegalStateException("リンク競合: " + from);
        undo.add(() -> {
            if (to.equals(portals.getWorldLink(from, type)) && !portals.removeWorldLink(from, to, type))
                throw new IllegalStateException("リンク解除失敗: " + from);
        });
        if (!portals.addWorldLink(from, to, type) || !to.equals(portals.getWorldLink(from, type)))
            throw new IllegalStateException("リンク作成失敗: " + from);
    }

    private boolean createWorld(String worldName, World.Environment environment, Long seed) {
        CreateWorldOptions options = CreateWorldOptions.worldName(worldName)
                .environment(environment)
                .worldType(WorldType.NORMAL);
        if (seed != null) {
            options.seed(seed);
        }
        return worldManager.createWorld(options).isSuccess();
    }

    /**
     * master セクションを実行 ("execute in <world> run <cmd>" を付与)
     */
    private void applyMasterCommands(String actualWorldName, FileConfiguration config, CommandSender player) {
        List<String> masterCommands = config.getStringList("master");
        if (masterCommands.isEmpty()) return;

        for (String cmd : masterCommands) {
            executeWorldCommand(actualWorldName, cmd);
        }
        player.sendMessage("[master]コマンド適用 -> " + actualWorldName);
    }

    /**
     * dimension_commands.overworld / nether / end を実行
     */
    private void applyDimensionCommands(String dimensionKey, String actualWorldName,
                                        FileConfiguration config, CommandSender player) {
        List<String> commands = config.getStringList("dimension_commands." + dimensionKey);
        if (commands.isEmpty()) {
            getLogger().info("[" + dimensionKey + "] 用のコマンドは未設定。");
            return;
        }
        for (String cmd : commands) {
            executeWorldCommand(actualWorldName, cmd);
        }
        player.sendMessage("[" + dimensionKey + "]コマンド適用 -> " + actualWorldName);
    }

    private void executeWorldCommand(String worldName, String command) {
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            throw new IllegalStateException("コマンド対象のワールドがロードされていません: " + worldName);
        }

        String[] parts = command.trim().split("\\s+");
        if (parts.length == 3 && parts[0].equalsIgnoreCase("gamerule")) {
            GameRule<?> gameRule = findGameRule(parts[1]);
            if (gameRule == null || !setGameRule(world, gameRule, parts[2])) {
                throw new IllegalStateException("ゲームルールの適用に失敗しました (" + worldName + "): " + command);
            }
            return;
        }
        if (parts.length == 2 && parts[0].equalsIgnoreCase("difficulty")) {
            try {
                world.setDifficulty(Difficulty.valueOf(parts[1].toUpperCase(Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException("難易度の適用に失敗しました (" + worldName + "): " + command);
            }
            return;
        }

        String finalCommand = command.replace("{world}", worldName);
        if (!Bukkit.dispatchCommand(Bukkit.getConsoleSender(), finalCommand)) {
            throw new IllegalStateException("コマンドの実行に失敗しました (" + worldName + "): " + finalCommand);
        }
    }

    private <T> boolean setGameRule(World world, GameRule<T> gameRule, String rawValue) {
        try {
            Object parsedValue;
            if (gameRule.getType() == Boolean.class) {
                if (!rawValue.equalsIgnoreCase("true") && !rawValue.equalsIgnoreCase("false")) {
                    return false;
                }
                parsedValue = Boolean.parseBoolean(rawValue);
            } else if (gameRule.getType() == Integer.class) {
                parsedValue = Integer.parseInt(rawValue);
            } else {
                return false;
            }
            return world.setGameRule(gameRule, gameRule.getType().cast(parsedValue));
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private GameRule<?> findGameRule(String name) {
        String key = ruleKey(name);
        for (GameRule<?> gameRule : Registry.GAME_RULE) {
            if (gameRule.getName().equalsIgnoreCase(name)
                    || gameRule.getKey().toString().equals(key)) {
                return gameRule;
            }
        }
        return null;
    }

    // Paper 26.x uses namespaced snake_case keys. Preserve old config.yml names.
    static String ruleKey(String name) {
        if (name.contains(":")) return name.toLowerCase(Locale.ROOT);
        String key = switch (name.toLowerCase(Locale.ROOT)) {
            case "doweathercycle", "do_weather_cycle" -> "advance_weather";
            case "dodaylightcycle", "do_daylight_cycle" -> "advance_time";
            case "keepinventory" -> "keep_inventory";
            case "mobgriefing" -> "mob_griefing";
            default -> name.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
        };
        return "minecraft:" + key;
    }
}
