package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.inventory.MobInventories;
import dev.kizuna.meridian.inventory.MobInventory;
import dev.kizuna.meridian.story.fabric.GhostGoods.Kind;
import dev.kizuna.meridian.story.fabric.TempleMarkets.Stall;
import dev.kizuna.meridian.story.fabric.client.ClientFrames;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.SimpleContainer;
import net.minecraft.world.SimpleMenuProvider;
import net.minecraft.world.inventory.ChestMenu;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.GameType;
import net.minecraft.world.phys.Vec3;
import static org.apache.commons.lang3.Validate.isTrue;

/**
 * 旧物摊新添的四十三样货在真客户端里的样子：每四样摆满一次柜台，一件件走「看货」「看下一件」。
 * 官造兵器、古物、面具各录一柜，头一件兵器还价买下；其余各柜只拍照。末了把四十三样放进一口箱子，图标拍在一张里。
 *
 * <p>货由 {@link GhostGoods#make} 按正式货单抽出来，只是挑着摆，不等四十夜的运气。
 * 帧存到 ../ghost-goods-frames/（frames.tsv 记段落），照片存到 ../ghost-goods-shots/。
 */
public final class GhostGoodsRecording implements FabricClientGameTest {
    static final String SCENE = "ghost-goods";
    private static final Path FRAMES = Path.of("../ghost-goods-frames");
    private static final Path SHOTS = Path.of("../ghost-goods-shots");
    private static final int WIDTH = 1280;
    private static final int HEIGHT = 720;
    private static final int OFFSET = 256;
    private static final int SETTLE = 200;
    private static final int EVERY = 2;
    private static final int GREET_TICKS = 40;
    private static final int WARE_TICKS = 40;
    private static final int DEAL_TICKS = 60;
    private static final int CHEST_TICKS = 60;
    /** 只拍照的那几柜：摆上一件等这么多刻，展示实体到了客户端再摆下一件。 */
    private static final int QUICK = 6;
    private static final int GUI_SCALE = 2;
    private static final double CHAT_WIDTH = 0.6;
    private static final double BRIGHT = 1.0;
    private static final int WIDE_FOV = 70;
    private static final int CLOSE_FOV = 50;
    private static final float ASIDE = 8;
    private static final double EYE = 1.62;
    private static final double CHEST = 1.1;
    /** 看货的机位：柜台正前方这么远，眼睛比货的平均高度高一点；视线压低，货落在画面上半截，不被聊天框盖住。 */
    private static final double WARE_AHEAD = 2.7;
    private static final double WARE_EYE = 0.3;
    private static final double WARE_DROP = 0.35;
    private static final int SILVER = 20;
    private static final int COPPER = 64;
    private static final int SHELF = 4;
    private static final int DRAWS = 5000;
    private static final int GOODS = 43;
    /** 不算这一批的：测试包往兵器标签里塞的原版重锤，暗器仓自己加的货。 */
    private static final Set<String> OTHERS = Set.of("minecraft", "meridian_hidden_weapons");
    /** 照旧甲货单里新添的十一件；前面那九件早先就有。 */
    private static final int OLD_ARMORS = 9;

    private record Good(Kind kind, String id) { }

    private final List<String> rows = new ArrayList<>();
    private final List<ItemStack> all = new ArrayList<>();
    private MidnightScene scene;

    @Override
    public void runTest(ClientGameTestContext context) {
        if (!SCENE.equals(System.getProperty("meridian.story.scene"))) {
            return;
        }
        try (var world = context.worldBuilder().create()) {
            world.getConnection().waitForChunksRender();
            var host = world.getServer();
            host.runCommand("gamerule spawn_monsters false");
            host.runCommand("gamerule spawn_wandering_traders false");
            host.runCommand("weather clear");
            host.runCommand("gamerule advance_time false");
            host.runOnServer(server -> {
                var player = GhostMarketRecording.player(server);
                player.setGameMode(GameType.ADVENTURE);
                scene = new MidnightScene(player, player.blockPosition().east(OFFSET));
                scene.midnight(MidnightScene.MarketOutcome.ANY);
                player.getInventory().add(VenueScene.coins("silver_fragment", SILVER));
                player.getInventory().add(VenueScene.coins("copper_cash", COPPER));
                scene.invite();
            });
            context.runOnClient(client -> {
                client.options.guiScale().set(GUI_SCALE);
                client.options.chatWidth().set(CHAT_WIDTH);
                client.options.gamma().set(BRIGHT);
            });
            context.waitTicks(SETTLE);
            Files.createDirectories(FRAMES);
            Files.createDirectories(SHOTS);

            var arms = host.computeOnServer(server -> goods(GhostGoods.TEMPLE_ARMS, Kind.ARMS));
            var relics = host.computeOnServer(server -> goods(GhostGoods.TEMPLE_RELICS, Kind.RELIC));
            var armors = GhostGoods.ARMORS.stream().skip(OLD_ARMORS).map(id -> new Good(Kind.ARMOR, id)).toList();
            isTrue(arms.size() + relics.size() + armors.size() == GOODS, "新添的货不是四十三样：兵器 %d、古物 %d、面具衣物 %d",
                    arms.size(), relics.size(), armors.size());
            for (var group : List.of(arms, relics, armors)) {
                for (int from = 0; from < group.size(); from += SHELF) {
                    shelf(context, host, group.subList(from, Math.min(group.size(), from + SHELF)), from == 0);
                    if (from == 0 && group == arms) {
                        buy(context, host, arms.getFirst());
                    }
                }
            }
            chest(context, host);
            Files.writeString(FRAMES.resolve("frames.tsv"), "frame\tpart\n" + String.join("\n", rows) + "\n");
            Files.writeString(Path.of("../clienttest-results.txt"), "success=true\n");
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static List<Good> goods(net.minecraft.tags.TagKey<net.minecraft.world.item.Item> tag, Kind kind) {
        var goods = new ArrayList<Good>();
        BuiltInRegistries.ITEM.getTagOrEmpty(tag).forEach(item -> {
            var id = BuiltInRegistries.ITEM.getKey(item.value());
            if (!OTHERS.contains(id.getNamespace())) {
                goods.add(new Good(kind, id.toString()));
            }
        });
        return goods;
    }

    /** 换上这几样货，走到摊前，一件件看过去，最后拍一张柜台。 */
    private void shelf(ClientGameTestContext context, TestServerContext host, List<Good> goods, boolean filmed) {
        host.runOnServer(server -> {
            stock(server, goods);
            scene.greet(Stall.WARES);
        });
        aim(context, host, false);
        if (filmed) {
            record(context, "greet", GREET_TICKS);
        }
        aim(context, host, true);
        for (int lot = 0; lot < goods.size(); lot++) {
            int action = lot == 0 ? GhostCounter.LOOK : GhostCounter.NEXT;
            int index = lot;
            var id = goods.get(lot).id();
            host.runOnServer(server -> {
                isTrue(scene.act(Stall.WARES, action), "看货没成：%s", id);
                isTrue(scene.lot() == index, "轮到的不是 %s，是第 %d 件", id, scene.lot());
                isTrue(GhostWares.shown(server.overworld(), scene.site, Stall.WARES, index), "%s 没摆上柜台", id);
            });
            if (filmed) {
                record(context, id, WARE_TICKS);
            } else {
                context.waitTicks(QUICK);
            }
        }
        shoot(context, String.format(Locale.ROOT, "shelf-%02d-%s", all.size() / SHELF,
                goods.getFirst().kind().key()));
    }

    /** 看回头一件，问价、压一成、买下，货要真到手里。 */
    private void buy(ClientGameTestContext context, TestServerContext host, Good good) {
        act(host, GhostCounter.NEXT, good);
        aim(context, host, false);
        for (int action : new int[] {GhostCounter.ASK, GhostCounter.CUT_SMALL, GhostCounter.PAY}) {
            act(host, action, good);
            record(context, action == GhostCounter.ASK ? "ask" : action == GhostCounter.PAY ? "pay" : "cut", DEAL_TICKS);
        }
        host.runOnServer(server -> {
            var inventory = GhostMarketRecording.player(server).getInventory();
            int slot = -1;
            for (int i = 0; i < inventory.getContainerSize(); i++) {
                if (named(inventory.getItem(i), good)) {
                    slot = i;
                }
            }
            isTrue(slot >= 0 && scene.record().getBought(), "付了钱，%s 没到手", good.id());
            var bought = inventory.getItem(slot);
            inventory.setItem(slot, ItemStack.EMPTY);
            inventory.setSelectedSlot(0);
            var held = inventory.getItem(0);
            inventory.setItem(0, bought);
            inventory.add(held);
        });
        record(context, "bought", DEAL_TICKS);
        shoot(context, "bought");
    }

    private void act(TestServerContext host, int action, Good good) {
        host.runOnServer(server -> isTrue(scene.act(Stall.WARES, action), "买 %s 时第 %d 步没成", good.id(), action));
    }

    private void chest(ClientGameTestContext context, TestServerContext host) {
        isTrue(all.size() == GOODS, "只看了 %d 样货", all.size());
        host.runOnServer(server -> {
            var box = new SimpleContainer(54);
            for (int slot = 0; slot < all.size(); slot++) {
                box.setItem(slot, all.get(slot).copy());
            }
            GhostMarketRecording.player(server).openMenu(new SimpleMenuProvider(
                    (id, inventory, player) -> ChestMenu.sixRows(id, inventory, box), Component.literal("鬼市新货")));
        });
        context.waitTicks(QUICK);
        for (int tick = 0; tick < CHEST_TICKS; tick++) {
            context.waitTick();
            capture(context, tick, "icons");
        }
        context.runOnClient(client -> ClientFrames.capture(client, SHOTS.resolve("icons.png"), WIDTH, HEIGHT));
    }

    /** 摊主背囊里旧的鬼市货全撤掉，换上这几样；签、件号、要价的写法同 GhostGoods.mark。 */
    private void stock(MinecraftServer server, List<Good> goods) {
        var level = server.overworld();
        var bag = MobInventories.open(scene.site.actor(level, Stall.WARES));
        for (int slot = 0; slot < MobInventory.SIZE; slot++) {
            if (GhostGoods.ware(bag.peek(slot)).isPresent()) {
                bag.exchange(slot, ItemStack.EMPTY);
            }
        }
        GhostWares.clear(level, scene.site);
        for (int lot = 0; lot < goods.size(); lot++) {
            var good = goods.get(lot);
            var item = draw(server, good);
            all.add(item.copy());
            var ware = new CompoundTag();
            ware.putString("stall", Stall.WARES.name());
            ware.putInt("lot", lot);
            ware.putString("kind", good.kind().name());
            ware.putInt("price", good.kind().tier.low);
            ware.putString("dirty", good.kind().dirty ? GhostGoods.DIRTY_PLAIN : "");
            CustomData.update(DataComponents.CUSTOM_DATA, item, tag -> {
                tag.putString(GhostGoods.TICKET, GhostGoods.ticket(scene.site));
                tag.put(GhostGoods.WARE, ware);
            });
            int count = item.getCount();
            isTrue(bag.insert(item) == count, "%s 放不进摊主的背囊", good.id());
        }
    }

    /** 照正式货单抽，抽到这一样为止；没有自己那句摆货话的也算没有。 */
    private ItemStack draw(MinecraftServer server, Good good) {
        var level = server.overworld();
        for (int i = 0; i < DRAWS; i++) {
            var made = GhostGoods.make(level, scene.site, good.kind(), level.getRandom())
                    .filter(stack -> named(stack, good) && GhostGoods.voiced(good.kind(), stack));
            if (made.isPresent()) {
                return made.get();
            }
        }
        throw new IllegalStateException("货单里抽不到 " + good.id());
    }

    private static boolean named(ItemStack stack, Good good) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(good.id());
    }

    /** 看摊主用旧物摊那一处机位；close 时换到柜台正前方：货都朝来客摆，从旁边只看得到一条边。 */
    private void aim(ClientGameTestContext context, TestServerContext host, boolean close) {
        host.runOnServer(server -> {
            var player = GhostMarketRecording.player(server);
            player.getAbilities().mayfly = true;
            player.getAbilities().flying = true;
            player.onUpdateAbilities();
            var feet = GhostMarketRecording.waresSpot(scene.site);
            var target = scene.site.actor(server.overworld(), Stall.WARES).position().add(0, CHEST, 0);
            if (close) {
                var cells = scene.site.counter(Stall.WARES);
                var goods = Vec3.ZERO;
                for (var cell : cells) {
                    goods = goods.add(cell.getX() + 0.5, GhostWares.surface(server.overworld(), cell), cell.getZ() + 0.5);
                }
                goods = goods.scale(1.0 / cells.size());
                feet = goods.add(Vec3.directionFromRotation(0, scene.site.facing(Stall.WARES)).scale(WARE_AHEAD))
                        .add(0, WARE_EYE - EYE, 0);
                target = goods.add(0, -WARE_DROP, 0);
            }
            GhostMarketRecording.look(player, feet, target);
            if (!close) {
                player.teleportTo(player.level(), feet.x, feet.y, feet.z, Set.of(), player.getYRot() - ASIDE,
                        player.getXRot(), true /* resetCamera */);
            }
        });
        context.runOnClient(client -> client.options.fov().set(close ? CLOSE_FOV : WIDE_FOV));
        context.waitTicks(QUICK);
    }

    private void record(ClientGameTestContext context, String part, int ticks) {
        for (int tick = 0; tick < ticks; tick++) {
            context.waitTick();
            // 抽签窗会自己弹出来，盖住画面。
            context.runOnClient(client -> client.gui.setScreen(null));
            capture(context, tick, part);
        }
    }

    private void capture(ClientGameTestContext context, int tick, String part) {
        if (tick % EVERY == 0) {
            var path = FRAMES.resolve(String.format(Locale.ROOT, "frame-%04d.png", rows.size()));
            context.runOnClient(client -> ClientFrames.capture(client, path, WIDTH, HEIGHT));
            rows.add(rows.size() + "\t" + part);
        }
    }

    private static void shoot(ClientGameTestContext context, String name) {
        context.runOnClient(client -> {
            client.gui.setScreen(null);
            ClientFrames.capture(client, SHOTS.resolve(name + ".png"), WIDTH, HEIGHT);
        });
    }
}
