package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.story.fabric.client.ChatChoices;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Contact;
import dev.kizuna.meridian.story.server.WuxiaRules.Fact;
import dev.kizuna.meridian.story.server.WuxiaRules.Fare;
import dev.kizuna.meridian.story.server.WuxiaRules.Path;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.gamerules.GameRules;

/**
 * 渡口旧案实拍：在村钟北边放下一座清江渡（超平坦世界没有水岸，江面往北接出一段）。平常出身问剑、证钱已退，
 * 潜行问船娘、真点 [问渡] 拿到抄件；坐上第五席后再点 [清江渡约战]，她先去渡口；走到码头平台踏上石阶开场，
 * 一级一级逼她退到水边，拍石阶约战；她站定后左键真打中她，占第四席、听她说出船离岸前就漏；
 * 再右键真翻开抄件，翻到第三页，拍那一行改过的口供。两张：石阶约战、抄件那一页。
 */
public final class WuxiaFerryClient implements ClientModInitializer {
    private enum Stage { PREPARE, ARRIVE, ASK, CHALLENGE, ENTER, DRIVE, STRIKE, WON, BOOK, DONE }

    private static final String SCENE = "wuxia_ferry";
    private static final int LIMIT = 8000;
    private static final int SETTLE = 24;
    private static final int AWAY = 96;
    private static final int VIEW_BACK = 3;
    /** 她退到水边站定时拍：来人在上两级，亭子、石阶、江面和泊着的小舢板都入画。 */
    private static final int SHOT_STEP = QingjiangFerry.STEPS.size() - 1;
    /** 清江渡的石阶入水线在擂台北边这么远，整座渡口不压擂台和钟边。 */
    private static final int FERRY_NORTH = 60;
    /** 超平坦世界的地面在 y −61，码头模板深 32 格：江面放在 y −43。 */
    private static final int WATER = -43;
    private static final int RIVER = 48;
    private static final int RIVER_WIDE = 40;
    private final ChatChoices choices = new ChatChoices(WuxiaRoad.ACTION);
    private Stage stage = Stage.PREPARE;
    private boolean capturing;
    private boolean shot;
    private boolean pressed;
    private WuxiaScene scene;
    private QingjiangFerry.Site site;
    private UUID id;
    private int ticks;
    private int steady;
    private int next;

    @Override
    public void onInitializeClient() {
        if (SCENE.equals(System.getProperty("meridian.story.scene"))) {
            choices.listen();
            ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        }
    }

    private void tick(Minecraft client) {
        if (stage == Stage.DONE || capturing) {
            return;
        }
        try {
            if (++ticks > LIMIT) {
                throw new IllegalStateException("旧渡实拍超时 " + stage);
            }
            var server = client.getSingleplayerServer();
            if (server == null || client.player == null || client.gui.overlay() != null) {
                return;
            }
            client.gui.toastManager().clear();
            id = client.player.getUUID();
            advance(client, server);
        } catch (RuntimeException failed) {
            finish(client, failed.toString());
        }
    }

    private void advance(Minecraft client, MinecraftServer server) {
        switch (stage) {
            case PREPARE -> {
                if (server.submit(() -> prepare(player(server))).join()) {
                    stage = Stage.ARRIVE;
                }
            }
            case ARRIVE -> {
                if (server.submit(() -> scene.ready()).join()
                        && client.levelRenderer.isSectionCompiledAndVisible(scene.village.bell())) {
                    client.gui.hud.getChat().clearMessages(false /* clearSentHistory */);
                    server.submit(this::opening).join();
                    stage = Stage.ASK;
                }
            }
            case ASK -> {
                // 证钱已退、尚未入榜：船娘的头一项就是 [问渡]。
                look(client);
                click(client, () -> {
                    if (!server.submit(() -> journey().getFerry().getAsked()).join()) {
                        return false;
                    }
                    server.submit(this::seated).join();
                    stage = Stage.CHALLENGE;
                    return true;
                });
            }
            case CHALLENGE -> {
                look(client);
                click(client, () -> {
                    if (!server.submit(() -> StoryChat.wuxia.visits.active(id)).join()) {
                        return false;
                    }
                    server.submit(() -> scene.move(site.at(QingjiangFerry.TOP))).join();
                    stage = Stage.ENTER;
                    return true;
                });
            }
            case ENTER -> {
                // 她先去了清江渡：人到码头平台、踏上石阶，她在亭下现身开场。
                if (server.submit(() -> StoryChat.wuxia.ferryBouts.active(id)).join()) {
                    // 第一人称从亭下往下看：她在下面，第三人称从背后看会被自己挡住。
                    client.options.setCameraType(CameraType.FIRST_PERSON);
                    next = 1;
                    server.submit(() -> scene.move(site.at(QingjiangFerry.BRINK))).join();
                    stage = Stage.DRIVE;
                }
            }
            case DRIVE -> drive(client, server);
            case STRIKE -> {
                // 她在水边站定：左键当面打她一下，和玩家手上的操作同一条网络路径。
                var witness = witness(client).orElseThrow(() -> new IllegalStateException("客户端看不到叶停桨"));
                client.player.lookAt(Anchor.EYES, witness.getEyePosition());
                if (!pressed) {
                    client.gameMode.attack(client.player, witness);
                    client.player.swing(InteractionHand.MAIN_HAND);
                    pressed = true;
                }
                if (server.submit(() -> journey().getSeat() == WuxiaRules.FOURTH_SEAT).join()) {
                    stage = Stage.WON;
                }
            }
            case WON -> {
                // 第四席到手、她说出船离岸前就漏；抄件拿到主手，右键真翻开。
                if (++steady < SETTLE) {
                    return;
                }
                steady = 0;
                client.options.setCameraType(CameraType.FIRST_PERSON);
                server.submit(this::holdCopy).join();
                client.gameMode.useItem(client.player, InteractionHand.MAIN_HAND);
                stage = Stage.BOOK;
            }
            case BOOK -> {
                if (!(client.gui.screen() instanceof BookViewScreen book)) {
                    return;
                }
                book.setPage(WuxiaCopy.ALTERED_PAGE - 1);
                if (++steady < SETTLE) {
                    return;
                }
                steady = 0;
                if (!server.submit(() -> WuxiaRules.knows(journey(), Fact.ALTERED_LINE)).join()) {
                    throw new IllegalStateException("翻开抄件没认出改过的那一行 " + journey().getFerry());
                }
                capture(client, "copy", () -> finish(client, ""));
            }
            default -> { }
        }
    }

    private void drive(Minecraft client, MinecraftServer server) {
        // 每回走到她上一级，等她退下去站稳再走；退到水边站定时拍一张，再转去出手。
        look(client);
        boolean settled = server.submit(() -> StoryChat.wuxia.ferryBouts.step(id).equals(Optional.of(next))
                && StoryChat.wuxia.ferryBouts.settled(id)).join();
        if (!settled) {
            if (!server.submit(() -> StoryChat.wuxia.ferryBouts.active(id)).join()) {
                throw new IllegalStateException("石阶上的场次提前收了 " + journey().getMatchesMap());
            }
            return;
        }
        if (next == SHOT_STEP && !shot) {
            // 清江渡离钟边几十格，刚走过来时那几块还没画出来：她和脚下那一段都画好了再等几拍。
            var her = witness(client);
            if (her.isEmpty() || !client.levelRenderer.isSectionCompiledAndVisible(her.get().blockPosition())
                    || !client.levelRenderer.isSectionCompiledAndVisible(client.player.blockPosition())) {
                steady = 0;
                return;
            }
            if (++steady < SETTLE) {
                return;
            }
            steady = 0;
            capture(client, "duel", () -> shot = true);
            return;
        }
        var steps = QingjiangFerry.STEPS;
        var from = steps.get(next - 1);
        server.submit(() -> scene.move(site.at(from))).join();
        if (next == steps.size() - 1) {
            stage = Stage.STRIKE;
        } else {
            next++;
        }
    }

    private ServerPlayer player(MinecraftServer server) {
        return server.getPlayerList().getPlayer(id);
    }

    private boolean prepare(ServerPlayer player) {
        if (player == null || CrisisEncounters.current(player).isEmpty()) {
            return false;
        }
        var server = player.level().getServer();
        var commands = server.getCommands();
        commands.performPrefixedCommand(server.createCommandSourceStack(),
                "meridian debug origin set " + player.getScoreboardName() + " " + PhysiqueScene.ORDINARY);
        commands.performPrefixedCommand(server.createCommandSourceStack(), "time set noon");
        // 和平难度下她那一桨打不到人；超平坦世界里的史莱姆碰到任一方都算搅场：关掉自然刷怪，清走已在场的敌对生物。
        server.setDifficulty(Difficulty.NORMAL, true /* forced */);
        var level = server.overworld();
        level.getGameRules().set(GameRules.SPAWN_MONSTERS, false /* value */, server);
        var enemies = new ArrayList<Entity>();
        for (var entity : level.getAllEntities()) {
            if (entity instanceof Enemy) {
                enemies.add(entity);
            }
        }
        enemies.forEach(Entity::discard);
        scene = new WuxiaScene(player, player.blockPosition().east(AWAY));
        var shore = new BlockPos(scene.village.bell().getX(), WATER, scene.ring.getZ() - FERRY_NORTH);
        site = QingjiangFerry.aligned(shore, WATER, Rotation.NONE);
        QingjiangFerry.get(level).placeNow(level, site);
        river(level);
        return true;
    }

    /** 码头模板的江面只有一截：往北接出一段同高的水面，取景时看不到模板的边。 */
    private void river(net.minecraft.server.level.ServerLevel level) {
        for (int x = -RIVER_WIDE; x <= QingjiangFerry.PIER_WIDTH + RIVER_WIDE; x++) {
            for (int z = -RIVER; z < 0; z++) {
                var column = site.at(new BlockPos(x, 0, z));
                level.getChunkAt(column);
                for (int y = WATER - 3; y <= WATER; y++) {
                    var state = y == WATER - 3 ? Blocks.STONE.defaultBlockState() : Blocks.WATER.defaultBlockState();
                    level.setBlock(new BlockPos(column.getX(), y, column.getZ()), state, Block.UPDATE_CLIENTS);
                }
            }
        }
    }

    /** 点钟叫齐三人，问剑资质 55、证钱已退，潜行找船娘说话再退开几步，她和头顶的话都入画。 */
    private void opening() {
        // 这段拍的是钟边的戏，不是走来：先背对钟叫齐三人（没人看得见就当场站到位），再敲钟开场。
        scene.gatherOutOfSight();
        scene.ringBell();
        var player = scene.player;
        StoryChat.wuxia.records.change(player, (journey, day) -> WuxiaRules.start(journey, Path.SWORD,
                Path.SWORD.aptitude).flatMap(WuxiaRules::introduce).flatMap(next -> WuxiaRules.settle(next,
                Fare.REFUND)));
        for (Contact contact : Contact.values()) {
            scene.actor(contact).setCustomNameVisible(true /* visible */);
        }
        talk();
    }

    /** 第五席照正式擂约的结果记下，连同擂上胜后听到的那只手（擂约本身另有实拍），再找船娘约第四席。 */
    private void seated() {
        StoryChat.wuxia.records.change(scene.player, (journey, day) -> {
            var won = WuxiaRules.finish(journey, Contact.FIGHTER, WuxiaRules.Outcome.WON, day);
            return Optional.of(WuxiaRules.learn(won, Fact.SIGNER_HAND).orElse(won));
        });
        talk();
    }

    private void talk() {
        scene.talk(Contact.WITNESS);
        scene.move(scene.actor(Contact.WITNESS).blockPosition().west(VIEW_BACK));
    }

    private void holdCopy() {
        var inventory = scene.player.getInventory();
        for (int slot = 0; slot < inventory.getContainerSize(); slot++) {
            if (WuxiaCopy.serial(inventory.getItem(slot), scene.player.getUUID()) > 0) {
                var copy = inventory.removeItemNoUpdate(slot);
                inventory.setItem(inventory.getSelectedSlot(), copy);
                return;
            }
        }
        throw new IllegalStateException("背包里没有抄件");
    }

    private WuxiaJourney journey() {
        return StoryChat.wuxia.records.read(scene.player).orElseThrow();
    }

    /** 她约下以后先离开钟边、到清江渡才现身：看不到时先不转头。 */
    private Optional<Entity> witness(Minecraft client) {
        UUID witness = scene.village.identity(Contact.WITNESS);
        for (var entity : client.level.entitiesForRendering()) {
            if (entity.getUUID().equals(witness)) {
                return Optional.of(entity);
            }
        }
        return Optional.empty();
    }

    private void look(Minecraft client) {
        witness(client).ifPresent(entity -> client.player.lookAt(Anchor.EYES, entity.getEyePosition()));
    }

    /** 最新一张邀请的头一项：悬停稳住后真点它，服务端受理了才往下走。 */
    private void click(Minecraft client, java.util.function.BooleanSupplier accepted) {
        if (steady < 0) {
            if (accepted.getAsBoolean()) {
                steady = 0;
            }
            return;
        }
        if (!choices.offered() || !choices.locate(client)) {
            steady = 0;
            return;
        }
        choices.hover(client);
        if (++steady < SETTLE) {
            return;
        }
        choices.click(client);
        client.gui.setScreen(null);
        steady = -1;
    }

    private void capture(Minecraft client, String name, Runnable then) {
        capturing = true;
        Screenshot.takeScreenshot(client.gameRenderer.mainRenderTarget(), image -> {
            try (image) {
                image.writeToFile(java.nio.file.Path.of("../" + SCENE + "-" + name + ".png"));
                client.execute(() -> {
                    capturing = false;
                    try {
                        then.run();
                    } catch (RuntimeException failed) {
                        finish(client, failed.toString());
                    }
                });
            } catch (IOException failed) {
                client.execute(() -> finish(client, failed.toString()));
            }
        });
    }

    private void finish(Minecraft client, String error) {
        stage = Stage.DONE;
        capturing = false;
        try {
            Files.writeString(java.nio.file.Path.of("../clienttest-results.txt"),
                    "success=" + error.isEmpty() + "\nerror=" + error);
        } catch (IOException failed) {
            throw new UncheckedIOException(failed);
        }
        if (client.level != null) {
            client.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE);
        }
        client.stop();
    }
}
