package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.story.fabric.client.ChatChoices;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.WuxiaJourney;
import dev.kizuna.meridian.story.server.WuxiaRules;
import dev.kizuna.meridian.story.server.WuxiaRules.Contact;
import dev.kizuna.meridian.story.server.WuxiaRules.Path;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.BlockedAttackSource;
import dev.kizuna.meridian.vanilla.fabric.BlockedAttackBridge;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.commands.arguments.EntityAnchorArgument.Anchor;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.Difficulty;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.phys.Vec3;

/**
 * 江湖路首段实拍：平常出身在村钟前选问剑与资质，潜行和贺灯草说话、点 [上擂]，
 * 擂上举原版盾真挡下他的一拳后收盾还手，占第五席；再找他退掉多算的证钱，听他叫出名字与品德，最后用聊天指令查人物数值。
 * 取向、资质、对话、挡拳、胜后、线索、数值七张。
 */
public final class WuxiaClient implements ClientModInitializer {
    private enum Stage {
        PREPARE, ARRIVE, PATH, APTITUDE, STARTED, TALK, BOUT, BLOCKED, WON, FARE, CLUE, STATUS, DONE
    }

    private static final String SCENE = "wuxia";
    private static final int LIMIT = 6000;
    private static final int SETTLE = 24;
    /** 挡下以后他下一拳在一拍半后才到：只等几刻就拍，留足收盾还手的工夫。 */
    private static final int BLOCK_SETTLE = 4;
    private static final int AWAY = 96;
    private static final int VIEW_BACK = 4;
    private static final int APTITUDE_40 = 40;
    private final ChatChoices choices = new ChatChoices(WuxiaRoad.ACTION);
    private final AtomicBoolean blocked = new AtomicBoolean();
    private Stage stage = Stage.PREPARE;
    private boolean capturing;
    private boolean armed;
    private boolean raised;
    private boolean asked;
    private boolean walked;
    private WuxiaScene scene;
    private UUID id;
    private int ticks;
    private int steady;

    @Override
    public void onInitializeClient() {
        if (SCENE.equals(System.getProperty("meridian.story.scene"))) {
            choices.listen();
            // 挡拳只认原版盾挡下的这一拳：贺灯草打向本人。
            BlockedAttackBridge.registerObserver(event -> {
                if (scene != null && event.source() == BlockedAttackSource.SHIELD && event.target() == scene.player
                        && event.attacker().getUUID().equals(scene.village.identity(Contact.FIGHTER))) {
                    blocked.set(true /* blocked */);
                }
            });
            ClientTickEvents.END_CLIENT_TICK.register(this::tick);
        }
    }

    private void tick(Minecraft client) {
        if (stage == Stage.DONE || capturing) {
            return;
        }
        try {
            if (++ticks > LIMIT) {
                throw new IllegalStateException("江湖路实拍超时 " + stage);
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
                    server.submit(this::bell).join();
                    stage = Stage.PATH;
                }
            }
            case PATH -> {
                client.player.lookAt(Anchor.EYES, Vec3.atCenterOf(scene.village.bell()));
                offer(client, "path", () -> stage = Stage.APTITUDE);
            }
            case APTITUDE -> offer(client, "aptitude", () -> stage = Stage.STARTED);
            case STARTED -> {
                // 点击要等服务端下一刻受理；存下取向后再潜行找贺灯草。
                if (server.submit(this::started).join()) {
                    server.submit(this::askFighter).join();
                    stage = Stage.TALK;
                }
            }
            case TALK -> {
                client.player.lookAt(Anchor.EYES, fighter(client).getEyePosition());
                offer(client, "talk", () -> stage = Stage.BOUT);
            }
            case BOUT -> bout(client, server);
            case BLOCKED -> shoot(client, "block", BLOCK_SETTLE, () -> {
                // 松开右键收盾，左键当面还他一下：和玩家手上的操作同一条网络路径。
                client.options.keyUse.setDown(false /* down */);
                client.player.stopUsingItem();
                var fighter = fighter(client);
                client.gameMode.attack(client.player, fighter);
                client.player.swing(InteractionHand.MAIN_HAND);
                stage = Stage.WON;
            });
            case WON -> {
                // 收场后他回到钟北的站位，说出画押的手；走到他跟前拍这一句。
                if (!walked) {
                    if (!server.submit(() -> journey().getSeat() == WuxiaRules.FIFTH_SEAT).join()) {
                        return;
                    }
                    server.submit(this::standBack).join();
                    walked = true;
                }
                client.player.lookAt(Anchor.EYES, fighter(client).getEyePosition());
                shoot(client, "won", SETTLE, () -> {
                    client.options.setCameraType(CameraType.FIRST_PERSON);
                    server.submit(this::askFighter).join();
                    stage = Stage.FARE;
                });
            }
            case FARE -> {
                // 占席后他只剩证钱一事；真点 [退误款]，再问一句听他叫出名字和品德。
                client.player.lookAt(Anchor.EYES, fighter(client).getEyePosition());
                if (choices.locate(client)) {
                    choices.click(client);
                    client.gui.setScreen(null);
                    stage = Stage.CLUE;
                }
            }
            case CLUE -> {
                if (!asked) {
                    if (!server.submit(() -> journey().getMorality() == WuxiaRules.FARE).join()) {
                        return;
                    }
                    server.submit(this::askFighter).join();
                    asked = true;
                }
                client.player.lookAt(Anchor.EYES, fighter(client).getEyePosition());
                chat(client, "clue", () -> {
                    client.player.connection.sendCommand("meridian progression " + WuxiaRoad.NODE);
                    stage = Stage.STATUS;
                });
            }
            case STATUS -> {
                client.player.lookAt(Anchor.EYES, fighter(client).getEyePosition());
                String head = WuxiaRoad.PREFIX + "status.head";
                if (choices.messages().stream().anyMatch(message -> message.getContents()
                        instanceof TranslatableContents text && text.getKey().equals(head))) {
                    chat(client, "status", () -> finish(client, ""));
                }
            }
            default -> { }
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
        // 和平难度下生物的近战打在玩家身上折成零、连盾都碰不到，贺灯草的拳就落空；用普通难度。
        // 超平坦世界里游荡的史莱姆碰到任一方都算搅场：关掉自然刷怪，清走已在场的敌对生物。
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
        return true;
    }

    private void bell() {
        // 这段拍的是钟边的戏，不是走来：先背对钟叫齐三人（没人看得见就当场站到位），再敲钟开场。
        scene.gatherOutOfSight();
        scene.ringBell();
        // 退到钟西边几步朝东看：钟在正中，北边贺灯草、东边船娘、南边账房都入画，仍在点选项的距离内。
        for (Contact contact : Contact.values()) {
            scene.actor(contact).setCustomNameVisible(true /* visible */);
        }
        scene.move(scene.village.bell().west(VIEW_BACK));
    }

    /** 潜行找他说话，再退开几步：他整个人和头顶的话都入画，仍在点选项的距离内。 */
    private void askFighter() {
        scene.talk(Contact.FIGHTER);
        standBack();
    }

    private void standBack() {
        scene.move(scene.actor(Contact.FIGHTER).blockPosition().west(VIEW_BACK));
    }

    private boolean started() {
        var journey = journey();
        if (journey.getPath().isEmpty()) {
            return false;
        }
        if (!journey.getPath().equals(Path.SWORD.key) || journey.getAptitude() != APTITUDE_40) {
            throw new IllegalStateException("村钟存下的不是问剑与资质 40 " + journey);
        }
        return true;
    }

    private WuxiaJourney journey() {
        return StoryChat.wuxia.records.read(scene.player).orElseThrow();
    }

    /** 一张邀请到了：打开聊天、悬停第一项拍下，再真点它。 */
    private void offer(Minecraft client, String name, Runnable next) {
        if (!choices.locate(client)) {
            steady = 0;
            return;
        }
        choices.hover(client);
        if (++steady < SETTLE) {
            return;
        }
        steady = 0;
        capture(client, name, () -> {
            if (!choices.locate(client)) {
                throw new IllegalStateException("拍完找不到选项 " + name);
            }
            choices.click(client);
            client.gui.setScreen(null);
            next.run();
        });
    }

    private void bout(Minecraft client, MinecraftServer server) {
        // 开场后第三人称从背后看两人；副手递一面盾，客户端按住右键真举起来，等他打出的拳被盾挡下。
        if (!armed) {
            if (!server.submit(() -> StoryChat.wuxia.bouts.active(id)).join()) {
                return;
            }
            client.options.setCameraType(CameraType.THIRD_PERSON_BACK);
            server.submit(() -> scene.player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.SHIELD)))
                    .join();
            armed = true;
        }
        client.player.lookAt(Anchor.EYES, fighter(client).getEyePosition());
        if (!raised && client.player.getOffhandItem().is(Items.SHIELD)) {
            client.options.keyUse.setDown(true /* down */);
            client.gameMode.useItem(client.player, InteractionHand.OFF_HAND);
            raised = true;
        }
        if (blocked.get()) {
            stage = Stage.BLOCKED;
        }
    }

    private Entity fighter(Minecraft client) {
        UUID fighter = scene.village.identity(Contact.FIGHTER);
        for (var entity : client.level.entitiesForRendering()) {
            if (entity.getUUID().equals(fighter)) {
                return entity;
            }
        }
        throw new IllegalStateException("客户端看不到贺灯草");
    }

    private void shoot(Minecraft client, String name, int settle, Runnable next) {
        if (++steady < settle) {
            return;
        }
        steady = 0;
        capture(client, name, next);
    }

    /** 聊天里新到的几行要整段看清：开着聊天窗拍。 */
    private void chat(Minecraft client, String name, Runnable next) {
        if (!(client.gui.screen() instanceof ChatScreen)) {
            client.gui.hud.getChat().openScreen(net.minecraft.client.gui.components.ChatComponent.ChatMethod.MESSAGE,
                    ChatScreen::new);
            return;
        }
        if (++steady < SETTLE) {
            return;
        }
        steady = 0;
        capture(client, name, () -> {
            client.gui.setScreen(null);
            next.run();
        });
    }

    private void capture(Minecraft client, String name, Runnable next) {
        capturing = true;
        Screenshot.takeScreenshot(client.gameRenderer.mainRenderTarget(), image -> {
            try (image) {
                image.writeToFile(java.nio.file.Path.of("../" + SCENE + "-" + name + ".png"));
                client.execute(() -> {
                    capturing = false;
                    try {
                        next.run();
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
