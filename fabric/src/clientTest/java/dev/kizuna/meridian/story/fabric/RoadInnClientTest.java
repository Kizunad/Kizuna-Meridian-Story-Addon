package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.humanoid.fabric.StoryRaidFixture;
import dev.kizuna.meridian.story.fabric.client.ChatChoices;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.minecraft.client.CameraType;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Screenshot;
import net.minecraft.client.gui.components.ChatComponent.ChatMethod;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;

/**
 * 黑店客户端验收：只有穿戴、信物时不出喝酒按钮；悬停列出本次实名实数；改了背包再点旧按钮被拒、只刷新选项。
 * 另拍两张实景：黄昏前厅悬停喝酒选项，夜里后院的地窖、车辙和藏货处。
 */
public final class RoadInnClientTest implements ClientModInitializer {
    private static final String SCENE = "road_inn";
    private static final int LIMIT = 9000;
    private static final int SETTLE = 60;
    private static final BlockPos COLUMN = new BlockPos(4800, 0, -5200);
    private static final Identifier COPPER = Identifier.parse("meridian_currency:copper_cash");
    private static final Identifier ACTION = Identifier.parse("meridian_story:dialogue");
    private static final String DRINK = "story.meridian_story.road_inn.drink";
    private static final int COINS = 7;
    private static final int BREAD = 5;
    private static final int APPLES = 2;
    private static final int BEEF = 3;
    private static final int GOOD = 0;
    private static final int BAD = 99;
    private static final int NIGHT_VISION = 20 * 60;
    // 夜景从院子西北高处往东南看：后门、掀开的地窖板、车辙和藏货处同在一帧。
    private static final Vec3 NIGHT_EYE = new Vec3(-10, 12, -6);
    private static final Vec3 NIGHT_LOOK = new Vec3(6, 4, -5);
    // 黄昏从座位看碗和桌，掌柜在桌后，后墙窗外是柴房门。
    private static final Vec3 DUSK_LOOK = new Vec3(8.5, 5.4, 11.5);
    private static final int TOOLTIP_FRAMES = 10;
    private enum Stage { START, ENTER, BARE, REOPEN, RISKY, HOVER, HOVERED, STALE, DRINK, CLICK, SLEEP, CELLAR, NIGHT,
        DONE }

    private final ChatChoices choices = new ChatChoices();
    private Stage stage = Stage.START;
    private InnScene scene;
    private Component offer;
    private int offers;
    private int seen;
    private int ticks;
    private int wait;
    private boolean capturing;

    @Override
    public void onInitializeClient() {
        if (SCENE.equals(System.getProperty("meridian.story.scene"))) {
            choices.listen();
            ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
                if (!overlay && message.getSiblings().stream().anyMatch(part ->
                        part.getStyle().getClickEvent() instanceof ClickEvent.Custom click && ACTION.equals(click.id()))) {
                    offer = message;
                    offers++;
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
                throw new IllegalStateException("黑店取景超时 " + stage);
            }
            var server = client.getSingleplayerServer();
            if (server == null || client.player == null || client.gui.overlay() != null) {
                return;
            }
            client.gui.toastManager().clear();
            var id = client.player.getUUID();
            switch (stage) {
                case START -> stage = server.submit(() -> start(server.getPlayerList().getPlayer(id))).join();
                case ENTER -> stage = server.submit(() -> enter(server.getPlayerList().getPlayer(id))).join();
                case BARE -> {
                    if (offers > seen) {
                        seen = offers;
                        if (hasDrink(offer)) {
                            throw new IllegalStateException("只有穿戴和信物时仍报了喝酒");
                        }
                        stage = Stage.REOPEN;
                    }
                }
                case REOPEN -> stage = server.submit(() -> risky(server.getPlayerList().getPlayer(id))).join();
                case RISKY -> {
                    if (offers > seen) {
                        seen = offers;
                        checkHover(offer);
                        server.submit(() -> frameTable(server.getPlayerList().getPlayer(id))).join();
                        wait = 0;
                        stage = Stage.HOVER;
                    }
                }
                case HOVER -> {
                    if (client.gui.screen() instanceof LevelLoadingScreen) {
                        wait = 0;
                        return;
                    }
                    if (++wait > SETTLE && choices.locate(client)) {
                        choices.hover(client);
                        wait = 0;
                        stage = Stage.HOVERED;
                    }
                }
                case HOVERED -> {
                    // 悬停后多画几帧，等提示框真正画出来再截。
                    choices.hover(client);
                    if (++wait > TOOLTIP_FRAMES) {
                        capture(client, "road-inn-dusk", Stage.STALE);
                    }
                }
                case STALE -> {
                    server.submit(() -> shrinkBread(server.getPlayerList().getPlayer(id))).join();
                    choices.click(client);
                    stage = Stage.DRINK;
                }
                case DRINK -> {
                    if (offers > seen) {
                        seen = offers;
                        server.submit(() -> unchanged(server.getPlayerList().getPlayer(id))).join();
                        stage = Stage.CLICK;
                    }
                }
                case CLICK -> {
                    if (choices.locate(client)) {
                        choices.click(client);
                        client.gui.setScreen(null);
                        stage = Stage.SLEEP;
                    }
                }
                case SLEEP -> stage = server.submit(() -> recover(server.getPlayerList().getPlayer(id))).join();
                case CELLAR -> {
                    stage = server.submit(() -> cellar(server.getPlayerList().getPlayer(id))).join();
                    if (stage == Stage.NIGHT) {
                        client.options.setCameraType(CameraType.THIRD_PERSON_BACK);
                        client.gui.setScreen(null);
                        wait = 0;
                    }
                }
                case NIGHT -> {
                    if (client.gui.screen() instanceof LevelLoadingScreen) {
                        wait = 0;
                        return;
                    }
                    if (++wait == SETTLE) {
                        client.gui.hud.getChat().openScreen(ChatMethod.MESSAGE, ChatScreen::new);
                    } else if (wait > SETTLE * 2) {
                        capture(client, "road-inn-night", Stage.DONE);
                    }
                }
                default -> { }
            }
        } catch (RuntimeException failed) {
            finish(client, failed.toString());
        }
    }

    // ---- 服务端各步 ----

    private Stage start(ServerPlayer player) {
        if (player == null || CrisisEncounters.current(player).isEmpty()) {
            return Stage.START;
        }
        var server = player.level().getServer();
        var commands = server.getCommands();
        var source = server.createCommandSourceStack();
        commands.performPrefixedCommand(source, "difficulty easy");
        commands.performPrefixedCommand(source, "weather clear");
        commands.performPrefixedCommand(source, "gamerule spawn_monsters false");
        commands.performPrefixedCommand(source, "meridian debug origin set " + player.getScoreboardName()
                + " meridian_story:ordinary");
        player.setGameMode(GameType.SURVIVAL);
        scene = new InnScene(player, COLUMN);
        return Stage.ENTER;
    }

    private Stage enter(ServerPlayer player) {
        // 远传进来的同一刻店里人位的区块还没跑实体，正式逻辑不开场；像真人一样在前厅站到区块载好。
        if (!scene.loaded()) {
            return Stage.ENTER;
        }
        carry(player, new ItemStack(Items.IRON_SWORD), new ItemStack(Items.LEATHER_HELMET), token());
        if (!scene.meet()) {
            throw new IllegalStateException("黄昏进前厅没有开场");
        }
        return Stage.BARE;
    }

    private Stage risky(ServerPlayer player) {
        // 这一桌离开前厅收场，再过冷却，带上一钱两食重进前厅。机器吃紧时柴房那块区块可能还没载好，等它好了再走这一趟。
        if (!scene.loaded()) {
            return Stage.REOPEN;
        }
        scene.move(scene.site.at(RoadInns.ENTRANCE_STEP).south(4));
        scene.tick();
        StoryRaidFixture.roadClock(player, scene.view().facts().ticks() + BlackInn.REST);
        carry(player, new ItemStack(Items.IRON_SWORD), coins(COINS), new ItemStack(Items.BREAD, BREAD),
                new ItemStack(Items.APPLE, APPLES), new ItemStack(Items.COOKED_BEEF, BEEF), token());
        scene.move(scene.site.at(RoadInns.SEAT));
        if (!scene.meet()) {
            throw new IllegalStateException("冷却后没有重开");
        }
        return Stage.RISKY;
    }

    private boolean frameTable(ServerPlayer player) {
        look(player, Vec3.atBottomCenterOf(scene.site.at(RoadInns.SEAT)),
                Vec3.atLowerCornerOf(scene.site.origin()).add(DUSK_LOOK));
        return true;
    }

    private boolean shrinkBread(ServerPlayer player) {
        player.getInventory().getItem(2).shrink(1);
        return true;
    }

    private boolean unchanged(ServerPlayer player) {
        // 旧按钮被拒：案情仍在桌前，背包只少了刚才自己挪走的那一个面包。
        var c = scene.current();
        var inventory = player.getInventory();
        if (!c.getStage().equals(MountainEncounters.OPEN) || inventory.getItem(1).getCount() != COINS
                || inventory.getItem(2).getCount() != BREAD - 1 || inventory.getItem(3).getCount() != APPLES) {
            throw new IllegalStateException("旧按钮改了案情或背包：" + c.getStage());
        }
        scene.roll(BAD);
        return true;
    }

    private Stage recover(ServerPlayer player) {
        scene.tick();
        var c = scene.current();
        if (!c.getStage().equals(BlackInn.TRAIL)) {
            return Stage.SLEEP;
        }
        var bundle = scene.cacheAt(RoadInns.BUNDLE);
        scene.move(scene.cacheAt(RoadInns.STAND));
        scene.use(bundle);
        if (count(player, coins(COINS)) != COINS) {
            throw new IllegalStateException("赃包没有原数寻回");
        }
        return Stage.CELLAR;
    }

    private Stage cellar(ServerPlayer player) {
        // 第二桌：装醉到深夜反击，店家逃出后门，掀开地窖取一包；夜里从院子西侧高处取景。
        // 刚从藏货处回到座位，等店里人位的区块都在跑实体再开场。
        scene.move(scene.site.at(RoadInns.SEAT));
        if (!scene.loaded()) {
            return Stage.CELLAR;
        }
        StoryRaidFixture.roadClock(player, scene.view().facts().ticks() + BlackInn.REST);
        if (!scene.meet()) {
            throw new IllegalStateException("第二桌没有开场");
        }
        scene.roll(GOOD);
        scene.choose(BlackInn.PRETEND);
        scene.clock(BlackInn.LATE);
        scene.tick();
        scene.attack(scene.keeper());
        if (!scene.current().getStage().equals(BlackInn.CELLAR)) {
            throw new IllegalStateException("反击好签没有开地窖");
        }
        var pack = scene.site.at(RoadInns.PACKS.getFirst());
        scene.move(pack.above());
        scene.use(pack);
        var cache = Vec3.atCenterOf(RoadInns.get(player.level()).cache(scene.view().progress().getRoadside()
                .getMountainHistoryMap().values().stream().filter(done -> done.getInn().getCache() != 0)
                .findFirst().orElseThrow().getInn().getCache()).orElseThrow().at(RoadInns.BUNDLE));
        var origin = Vec3.atLowerCornerOf(scene.site.origin());
        player.addEffect(new MobEffectInstance(MobEffects.NIGHT_VISION, NIGHT_VISION));
        look(player, origin.add(NIGHT_EYE), origin.add(NIGHT_LOOK));
        writeShots(player, cache);
        return Stage.NIGHT;
    }

    private void writeShots(ServerPlayer player, Vec3 cache) {
        try {
            Files.writeString(Path.of("../road-inn-shots.txt"), "客栈原点 " + scene.site.origin().toShortString()
                    + "\n藏货包 " + BlockPos.containing(cache).toShortString()
                    + "\n玩家 " + player.blockPosition().toShortString() + "\n");
        } catch (IOException failed) {
            throw new java.io.UncheckedIOException(failed);
        }
    }

    // ---- 客户端检查与取景 ----

    private static boolean hasDrink(Component message) {
        return message.getSiblings().stream().anyMatch(part -> part.getContents() instanceof TranslatableContents key
                && DRINK.equals(key.getKey()) || part.getSiblings().stream().anyMatch(inner ->
                inner.getContents() instanceof TranslatableContents key && DRINK.equals(key.getKey())));
    }

    private static void checkHover(Component message) {
        if (!hasDrink(message)) {
            throw new IllegalStateException("有一钱两食却没有喝酒按钮");
        }
        String hover = message.getSiblings().stream()
                .map(part -> part.getStyle().getHoverEvent())
                .filter(HoverEvent.ShowText.class::isInstance).map(HoverEvent.ShowText.class::cast)
                .findFirst().orElseThrow().value().getString();
        var copper = name(BuiltInRegistries.ITEM.getValue(COPPER));
        boolean listed = hover.contains(copper) && hover.contains(String.valueOf(COINS))
                && hover.contains(name(Items.BREAD)) && hover.contains(String.valueOf(BREAD))
                && hover.contains(name(Items.APPLE));
        boolean guarded = !hover.contains(name(Items.IRON_SWORD))
                && !hover.contains(name(Items.COOKED_BEEF))
                && !hover.contains(name(Items.PAPER));
        if (!listed || !guarded) {
            throw new IllegalStateException("悬停清单不对：" + hover);
        }
    }

    private static String name(net.minecraft.world.item.Item item) {
        return new ItemStack(item).getHoverName().getString();
    }

    private static void look(ServerPlayer player, Vec3 feet, Vec3 target) {
        var direction = target.subtract(feet.add(0, player.getEyeHeight(), 0));
        float yaw = (float) Math.toDegrees(Math.atan2(-direction.x, direction.z));
        float pitch = (float) -Math.toDegrees(Math.atan2(direction.y, direction.horizontalDistance()));
        player.teleportTo(player.level(), feet.x, feet.y, feet.z, Set.of(), yaw, pitch, true /* resetCamera */);
    }

    private void capture(Minecraft client, String name, Stage next) {
        capturing = true;
        Screenshot.takeScreenshot(client.gameRenderer.mainRenderTarget(), image -> {
            try (image) {
                image.writeToFile(Path.of("../" + name + ".png"));
                client.execute(() -> {
                    stage = next;
                    capturing = false;
                    if (next == Stage.DONE) {
                        finish(client, null);
                    }
                });
            } catch (Exception failed) {
                client.execute(() -> finish(client, failed.toString()));
            }
        });
    }

    private void finish(Minecraft client, String error) {
        stage = Stage.DONE;
        try {
            Files.writeString(Path.of("../clienttest-results.txt"), "success=" + (error == null) + "\nerror=" + error);
        } catch (IOException failed) {
            throw new java.io.UncheckedIOException(failed);
        }
        if (client.level != null) {
            client.disconnectFromWorld(ClientLevel.DEFAULT_QUIT_MESSAGE);
        }
        client.stop();
    }

    // ---- 背包 ----

    private static void carry(ServerPlayer player, ItemStack... stacks) {
        var inventory = player.getInventory();
        inventory.clearContent();
        for (int slot = 0; slot < stacks.length; slot++) {
            inventory.setItem(slot, stacks[slot]);
        }
    }

    private static ItemStack coins(int count) {
        return new ItemStack(BuiltInRegistries.ITEM.getValue(COPPER), count);
    }

    private static ItemStack token() {
        var tag = new CompoundTag();
        tag.putString("inheritance", "road-inn-client");
        var stack = new ItemStack(Items.PAPER);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(tag));
        return stack;
    }

    private static int count(ServerPlayer player, ItemStack sample) {
        int total = 0;
        for (var stack : player.getInventory().getNonEquipmentItems()) {
            if (ItemStack.isSameItemSameComponents(stack, sample)) {
                total += stack.getCount();
            }
        }
        return total;
    }
}
