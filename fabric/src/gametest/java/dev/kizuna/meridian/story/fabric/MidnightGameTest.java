package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.currency.CurrencyService;
import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.story.fabric.MidnightScene.MarketOutcome;
import dev.kizuna.meridian.story.fabric.TempleMarkets.Stall;
import dev.kizuna.meridian.story.server.RoadsideRules;
import dev.kizuna.meridian.taunts.fabric.BubblePayload;
import dev.kizuna.meridian.undead.fabric.NightVisits;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.gametest.v1.GameTest;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

/** 鬼市：摊前对话里看货、问价、袖里还价、买下，收货人挑货付封银包，问来路被赶，多人留货，黎明散场，动手拉黑。 */
public final class MidnightGameTest {
    private static final BlockPos REGION = new BlockPos(7856, 0, 7856);
    private static final int SPACING = 256;
    private static final int TIMEOUT = 600;
    private static final int AWAY = 16;
    private static final int SECOND = 20;
    private static final int NIGHTS = 40;
    private static final String VISITOR_ID_PREFIX = "meridian_undead:night_visit/";

    private record Run(GameTestHelper test, StoryPlayer owner, MidnightScene scene) {
        void expect(boolean passed, String message) {
            test.assertTrue(passed, message);
        }

        ServerPlayer player() {
            return owner.player();
        }

        long count(ItemStack target) {
            var player = owner.player();
            return CurrencyService.get(player.level().getServer()).player(player).contents().stream()
                    .filter(stack -> stack.is(target.getItem())).mapToLong(ItemStack::getCount).sum();
        }
    }

    private static void run(GameTestHelper test, int lane, MarketOutcome outcome, Consumer<Run> exercise) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        PhysiqueGameTest.choose(test, owner, PhysiqueScene.ORDINARY).thenWaitUntil(() ->
                test.assertTrue(CrisisEncounters.current(owner.player()).isPresent(), "等待身体"))
                .thenExecute(() -> {
                    long before = test.getLevel().getOverworldClockTime();
                    try (owner) {
                        var scene = new MidnightScene(owner.player(), REGION.east(lane * SPACING));
                        scene.midnight(outcome);
                        scene.invite();
                        exercise.accept(new Run(test, owner, scene));
                    } catch (RuntimeException failure) {
                        test.fail(failure.toString());
                    } finally {
                        test.setTime(before);
                    }
                }).thenSucceed();
    }

    /** 身上的钱折成铜钱。 */
    static long wallet(ServerPlayer player) {
        long total = 0;
        for (var stack : CurrencyService.get(player.level().getServer()).player(player).contents()) {
            var id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).getPath();
            total += switch (id) {
                case "copper_cash" -> stack.getCount();
                case "silver_fragment" -> 100L * stack.getCount();
                case "cash_string", "silver_sycee" -> 1000L * stack.getCount();
                default -> 0;
            };
        }
        return total;
    }

    /** 恰好凑够 copper 文：碎银加铜钱，不用找零。 */
    static void purse(ServerPlayer player, int copper) {
        if (copper / 100 > 0) {
            player.getInventory().add(VenueScene.coins("silver_fragment", copper / 100));
        }
        if (copper % 100 > 0) {
            player.getInventory().add(VenueScene.coins("copper_cash", copper % 100));
        }
    }

    /** 拿走身上所有的钱。 */
    static void empty(ServerPlayer player) {
        var bag = player.getInventory();
        for (int slot = 0; slot < bag.getContainerSize(); slot++) {
            var id = net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(bag.getItem(slot).getItem());
            if (id.getNamespace().equals("meridian_currency")) {
                bag.setItem(slot, ItemStack.EMPTY);
            }
        }
    }

    static boolean holds(ServerPlayer player, MidnightScene s, Stall stall, int lot) {
        var bag = player.getInventory();
        for (int slot = 0; slot < bag.getContainerSize(); slot++) {
            var stack = bag.getItem(slot);
            if (GhostGoods.ticket(s.site).equals(GhostGoods.ticketOf(stack)) && GhostGoods.ware(stack)
                    .filter(w -> w.stall() == stall && w.lot() == lot).isPresent()) {
                return true;
            }
        }
        return false;
    }

    // ---------- 指路：灯、钟、传闻、货郎（新玩家走查 K11） ----------

    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:midnight")
    public void lampHangsOverTheTempleOnlyAtNight(GameTestHelper test) {
        run(test, 13, MarketOutcome.ANY, r -> {
            var s = r.scene();
            var level = r.player().level();
            var markets = TempleMarkets.get(level);
            var at = MarketSigns.lampAt(s.site);
            markets.tick(level);
            markets.tick(level);
            r.expect(MarketSigns.lamps(level, at).size() == 1, "子夜庙上没挂一盏鬼火");
            s.clock(s.site.dawn() + MidnightMarket.DAY / 4);
            markets.tick(level);
            r.expect(MarketSigns.lamps(level, at).isEmpty(), "白天鬼火没收");
        });
    }

    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:midnight")
    public void villagersTellTheWayAndShunTheBarred(GameTestHelper test) {
        run(test, 14, MarketOutcome.ANY, r -> {
            var s = r.scene();
            var p = r.player();
            var level = p.level();
            var markets = TempleMarkets.get(level);
            var origin = BlockPos.ZERO;
            r.expect(MarketSigns.direction(origin, origin.north(20)).equals("north")
                    && MarketSigns.direction(origin, origin.east(20).south(20)).equals("southeast")
                    && MarketSigns.direction(origin, origin.west(20)).equals("west"), "八方位算错");
            s.move(s.site.yard());
            // 只拨钟不跑庙市的 tick：这一案还开着，下面才能按动手拉黑。
            s.clock(s.site.dawn() + MidnightMarket.DAY / 4);
            var bell = s.site.yard().east(3);
            level.setBlockAndUpdate(bell, Blocks.BELL.defaultBlockState());
            // 原版只把「有人占着」的村庄兴趣点算作村子中心；刚摆的钟没村民认领，这里替村民把钟认下。
            r.expect(level.getPoiManager().take(type -> type.is(net.minecraft.world.entity.ai.village.poi.PoiTypes.MEETING),
                    (type, at) -> at.equals(bell), bell, 1).isPresent(), "钟没登记成聚会点");
            var villager = EntityTypes.VILLAGER.create(level, EntitySpawnReason.EVENT);
            villager.setPos(s.site.yard().getX() + 2.5, s.site.yard().getY(), s.site.yard().getZ() + 0.5);
            r.expect(level.isVillage(p.blockPosition()), "摆了钟还不算村子");
            long now = 1_000_000L;
            // 剧情人物也是村民的身子，站得比谁都近也不替村民说、不被转过身去。
            var seer = EntityTypes.VILLAGER.create(level, EntitySpawnReason.EVENT);
            seer.setPos(s.site.yard().getX() + 1.5, s.site.yard().getY(), s.site.yard().getZ() + 0.5);
            StorySkins.dress(seer, "blind_seer");
            level.addFreshEntity(seer);
            r.expect(!MarketSigns.rumor(p, markets, now, 0) && StoryPoses.acted(seer).isEmpty(), "剧情人物替村民说了鬼市");
            level.addFreshEntity(villager);
            r.expect(!MarketSigns.rumor(p, markets, now, now - MidnightMarket.DAY), "三日内又说了一遍");
            r.expect(MarketSigns.rumor(p, markets, now, 0), "村里没人说起鬼市");
            var seen = MarketSigns.word(p, markets);
            r.expect(seen.hearsay() == MarketSigns.Hearsay.SEEN && seen.direction().isPresent(), "有庙却没说方位");
            r.expect(r.owner().packets().filter(BubblePayload.class::isInstance).map(BubblePayload.class::cast)
                    .anyMatch(b -> b.entityId() == villager.getId() && b.line().equals(
                            seen.line("rumor", MarketSigns.voice(villager.getUUID(), 0)))), "传闻不是这个村民说的");
            var opening = MarketSigns.VILLAGER_OPENINGS.get(MarketSigns.voice(villager.getUUID(), 0)).gesture();
            r.expect(StoryPoses.acted(villager).equals(java.util.List.of(opening)),
                    "村民开口没比自己的手势：" + StoryPoses.acted(villager));
            markets.close(level, markets.site(s.altar), Optional.of(p.getUUID()));
            r.expect(MarketSigns.word(p, markets).hearsay() == MarketSigns.Hearsay.BARRED, "被赶出去的人听到的还是指路");
            r.expect(MarketSigns.rumor(p, markets, now, 0), "被赶出去的人没听到风声");
            r.expect(r.owner().packets().filter(BubblePayload.class::isInstance).map(BubblePayload.class::cast)
                    .anyMatch(b -> b.entityId() == villager.getId() && b.line().equals(
                            MarketSigns.word(p, markets).line("rumor", MarketSigns.voice(villager.getUUID(), 0)))),
                    "被赶的那句没说出来");
            r.expect(StoryPoses.acted(villager).equals(java.util.List.of(opening)),
                    "手势没做完又排了一套：" + StoryPoses.acted(villager));
        });
    }

    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:midnight")
    public void peddlerSpeaksOnceANight(GameTestHelper test) {
        run(test, 15, MarketOutcome.ANY, r -> {
            var s = r.scene();
            var p = r.player();
            var level = p.level();
            var markets = TempleMarkets.get(level);
            // 摊主也是流浪商人的身子：站在哪一摊前都不该替货郎开口。
            for (var stall : s.site.stalls()) {
                s.move(s.site.stall(stall));
                StoryChat.market.signs.peddler(p, markets);
            }
            level.getEntitiesOfClass(net.minecraft.world.entity.npc.wanderingtrader.WanderingTrader.class,
                    p.getBoundingBox().inflate(16)).forEach(keeper -> r.expect(
                            !StoryPoses.acted(keeper).contains(MarketSigns.PEDDLER_OPENING.gesture()), "摊主替货郎说了话"));
            s.move(s.site.yard());
            var trader = EntityTypes.WANDERING_TRADER.create(level, EntitySpawnReason.EVENT);
            trader.setPos(s.site.yard().getX() - 1.5, s.site.yard().getY(), s.site.yard().getZ() + 0.5);
            level.addFreshEntity(trader);
            StoryChat.market.signs.peddler(p, markets);
            StoryChat.market.signs.peddler(p, markets);
            long spoken = r.owner().packets().filter(BubblePayload.class::isInstance).map(BubblePayload.class::cast)
                    .filter(b -> b.entityId() == trader.getId()).count();
            r.expect(spoken == 1, "货郎一夜说了 " + spoken + " 句");
            r.expect(StoryPoses.acted(trader).equals(java.util.List.of(MarketSigns.PEDDLER_OPENING.gesture())),
                    "货郎开口没拍货包：" + StoryPoses.acted(trader));
        });
    }

    /** 指路的手势在剪辑索引里都有，登记的刻数和剪辑一样长：短了转身会落在上一个手势里、被锁住。 */
    @GameTest
    public void signGesturesMatchTheirClips(GameTestHelper test) {
        var acts = new java.util.ArrayList<>(MarketSigns.VILLAGER_OPENINGS);
        acts.add(MarketSigns.PEDDLER_OPENING);
        for (var hearsay : MarketSigns.Hearsay.values()) {
            acts.add(MarketSigns.villagerPoint(hearsay));
            acts.add(MarketSigns.peddlerPoint(hearsay));
        }
        for (var act : acts) {
            String path = "/assets/kizuna_players_animation/animations/gesture_" + act.gesture()
                    + "_robed.animation.json";
            try (var in = StoryPoses.class.getResourceAsStream(path)) {
                test.assertTrue(in != null, "没有剪辑 " + path);
                var clips = com.google.gson.JsonParser.parseString(new String(in.readAllBytes(), StandardCharsets.UTF_8))
                        .getAsJsonObject().getAsJsonObject("animations");
                double seconds = clips.entrySet().iterator().next().getValue().getAsJsonObject()
                        .get("animation_length").getAsDouble();
                test.assertTrue(Math.ceil(seconds * SECOND - 1.0e-6) == act.ticks(),
                        act.gesture() + " 剪辑 " + seconds + " 秒，登记 " + act.ticks() + " 刻");
            } catch (java.io.IOException failure) {
                throw new java.io.UncheckedIOException(failure);
            }
        }
        test.succeed();
    }

    /** 剧情仓自己放上鬼市的每一件（独有的兵器、杂物、书，伤者卷池里的残卷）都有摆货的一句，不会抽到了又摆不上。 */
    @GameTest
    public void everyStoryWareHasItsOwnLine(GameTestHelper test) {
        var missing = new java.util.ArrayList<String>();
        for (var pool : java.util.List.of(java.util.Map.entry(GhostGoods.TEMPLE_WARES, GhostGoods.Kind.CURIO),
                java.util.Map.entry(GhostGoods.TEMPLE_BOOKS, GhostGoods.Kind.WRITING),
                java.util.Map.entry(FallenCultivator.SCROLLS, GhostGoods.Kind.SCROLL))) {
            net.minecraft.core.registries.BuiltInRegistries.ITEM.getTagOrEmpty(pool.getKey()).forEach(item -> {
                var stack = new ItemStack(item.value());
                if (!GhostGoods.voiced(pool.getValue(), stack)) {
                    missing.add(GhostGoods.line(pool.getValue(), stack));
                }
            });
        }
        test.assertTrue(missing.isEmpty(), "这些货没有摆货台词，上不了摊：" + missing);
        test.succeed();
    }

    // ---------- 收货人与封银包 ----------

    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:midnight")
    public void trueParcelOpensAwayAfterReplacement(GameTestHelper test) {
        run(test, 0, MarketOutcome.SILVER, r -> redeem(r, MarketOutcome.SILVER));
    }

    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:midnight")
    public void falseParcelOpensAwayAfterRetirement(GameTestHelper test) {
        run(test, 1, MarketOutcome.PAPER, r -> redeem(r, MarketOutcome.PAPER));
    }

    private static void redeem(Run r, MarketOutcome outcome) {
        var s = r.scene();
        var p = r.player();
        var silver = VenueScene.coins("silver_fragment", 1);
        long before = r.count(silver);
        s.greet(Stall.BUYER);
        r.expect(s.act(Stall.BUYER, GhostCounter.LOOK), "收货人没翻看行囊");
        r.expect(s.record().getSilverFragments() == GhostCounter.Want.AMETHYST.silver
                && s.record().getPaper() == (outcome == MarketOutcome.PAPER), "收货人没按紫水晶报价");
        r.expect(s.act(Stall.BUYER, GhostCounter.SELL) && s.record().getSold(), "收货人未签发订单");
        r.expect(r.count(new ItemStack(Items.AMETHYST_SHARD)) == 0, "紫水晶没交出去");
        r.expect(r.count(silver) == before, "封银成了当夜可花的钱");
        s.greet(Stall.BUYER);
        r.expect(!s.act(Stall.BUYER, GhostCounter.LOOK) || s.record().getSilverFragments()
                == GhostCounter.Want.AMETHYST.silver, "一夜收了第二件");
        s.click(MarketOrders.OPEN, 0);
        r.expect(!s.record().getOpened(), "当夜拆开了银包");
        var bag = p.getInventory();
        int slot = bag.findSlotMatchingItem(bag.getNonEquipmentItems().stream()
                .filter(stack -> stack.is(Items.RABBIT_HIDE)).findFirst().orElseThrow());
        var old = bag.removeItemNoUpdate(slot);
        s.click(MarketOrders.REISSUE, 0);
        r.expect(s.record().getSerial() == 1, "未挂失补发新包");
        bag.add(old);
        s.clock(s.site.dawn());
        TempleMarkets.get(p.level()).tick(p.level());
        s.move(s.site.yard().south(AWAY));
        s.tick();
        s.click(MarketOrders.OPEN, 0);
        r.expect(!s.record().getOpened(), "旧签仍可核销");
        s.click(MarketOrders.OPEN, 1);
        r.expect(s.record().getClosed() && s.record().getOpened(), "异地拆封未结原订单");
        s.click(MarketOrders.OPEN, 1);
        if (outcome == MarketOutcome.SILVER) {
            r.expect(r.count(silver) == before + GhostCounter.Want.AMETHYST.silver, "真包没有恰付一次原银");
        } else {
            r.expect(r.count(silver) == before && r.count(new ItemStack(Items.PAPER)) == 1, "假包兑现有误");
        }
    }

    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:midnight")
    public void buyerPrefersStoryLootAndRefusesUnknownWeapons(GameTestHelper test) {
        run(test, 9, MarketOutcome.ANY, r -> {
            var s = r.scene();
            var p = r.player();
            p.getInventory().add(new ItemStack(Items.IRON_SWORD));
            r.expect(GhostCounter.pick(p).map(GhostCounter.Pick::want).orElse(null) == GhostCounter.Want.AMETHYST,
                    "认不出来历的兵器也收");
            p.getInventory().add(StolenGoods.foe(new ItemStack(Items.IRON_SWORD), "pursuer"));
            r.expect(GhostCounter.pick(p).map(GhostCounter.Pick::want).orElse(null) == GhostCounter.Want.FOE_WEAPON,
                    "仇家的兵器不比紫水晶先收");
            p.getInventory().add(InnGoods.packGoods(0).getFirst());
            s.greet(Stall.BUYER);
            r.expect(s.act(Stall.BUYER, GhostCounter.LOOK)
                    && s.record().getSilverFragments() == GhostCounter.Want.INN_LOOT.silver, "黑店赃物没开最高价");
        });
    }

    /** 用户 12-04：四个摊主各有自己的皮肤、闲时动作、说话手势，不借流浪商人的样子，也不互相借。 */
    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:midnight")
    public void eachKeeperWearsOwnSkinPoseAndGesture(GameTestHelper test) {
        run(test, 12, MarketOutcome.ANY, r -> {
            var s = r.scene();
            var level = r.player().level();
            var skins = new java.util.HashSet<String>();
            var poses = new java.util.HashSet<String>();
            var gestures = new java.util.HashSet<String>();
            for (var stall : s.site.stalls()) {
                var keeper = s.site.actor(level, stall);
                r.expect(keeper != null, "缺摊主：" + stall);
                r.expect(stall.skin.equals(keeper.getAttached(StorySkins.SKIN)), stall + " 没穿自己的皮肤");
                r.expect(keeper.entityTags().contains(StoryPoses.PLAYER_SKELETON)
                        && keeper.entityTags().contains(StoryPoses.PREFIX + stall.idle), stall + " 没摆自己的闲时动作");
                skins.add(stall.skin);
                poses.add(stall.idle);
                gestures.add(stall.gesture);
            }
            int n = s.site.stalls().size();
            r.expect(skins.size() == n && poses.size() == n && gestures.size() == n, "摊主之间借了皮肤、动作或手势");
            r.expect(s.site.actor(level, Stall.WARES).getMainHandItem().is(Items.LANTERN), "售货人手里没提灯");
            var seller = s.site.actor(level, Stall.MEDICINE);
            s.greet(Stall.MEDICINE);
            r.expect(seller.entityTags().contains(StoryPoses.ACT + Stall.MEDICINE.gesture), "药婆开口没比手势");
        });
    }

    // ---------- 售货摊：看货、问价、还价、买下 ----------

    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:midnight")
    public void frankDealerTakesTenOffAndHandsOverTheWare(GameTestHelper test) {
        run(test, 5, MarketOutcome.ANY, r -> {
            var s = r.scene();
            var p = r.player();
            var level = p.level();
            var stock = s.wares(Stall.WARES);
            r.expect(stock.size() >= 2 && stock.size() <= 4, "旧物摊不是两到四件货：" + stock.size());
            for (var stall : s.site.stalls()) {
                if (stall.sells()) {
                    r.expect(s.wares(stall).stream().allMatch(w -> w.kind().stall == stall), "货摆错了摊");
                }
            }
            s.greet(Stall.WARES);
            r.expect(s.act(Stall.WARES, GhostCounter.LOOK), "看货不成");
            int first = s.lot();
            r.expect(first >= 0 && GhostWares.shown(level, s.site, Stall.WARES, first), "货没摆上柜台");
            r.expect(s.act(Stall.WARES, GhostCounter.NEXT) && s.lot() != first, "看下一件没翻页");
            int lot = s.lot();
            r.expect(GhostWares.shown(level, s.site, Stall.WARES, lot), "下一件没摆上柜台");
            r.expect(s.act(Stall.WARES, GhostCounter.ASK), "问价不成");
            int ask = stock.stream().filter(w -> w.lot() == lot).findFirst().orElseThrow().price();
            r.expect(s.offer() == ask, "报价不是货上的价");
            r.expect(s.act(Stall.WARES, GhostCounter.CUT_SMALL), "还价不成");
            int deal = Math.round(ask * 90 / 100F);
            r.expect(s.offer() == deal, "爽快的摊主压一成没应：" + s.offer() + " / " + deal);
            purse(p, deal);
            long before = wallet(p);
            r.expect(s.act(Stall.WARES, GhostCounter.PAY), "买下不成");
            r.expect(holds(p, s, Stall.WARES, lot), "货没到手");
            r.expect(before - wallet(p) == deal, "钱扣得不对：" + (before - wallet(p)) + " / " + deal);
            r.expect(s.wares(Stall.WARES).stream().noneMatch(w -> w.lot() == lot), "卖掉的货还在摊上");
            r.expect(!GhostWares.shown(level, s.site, Stall.WARES, lot), "卖掉的货还摆在柜台上");
            r.expect(s.record().getBought(), "本案没记买过");
        });
    }

    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:midnight")
    public void stubbornBooksAndShrewdHerbsHaggleByTemper(GameTestHelper test) {
        run(test, 6, MarketOutcome.ANY, r -> {
            var s = r.scene();
            var p = r.player();
            empty(p);
            s.greet(Stall.BOOKS);
            r.expect(s.act(Stall.BOOKS, GhostCounter.LOOK) && s.act(Stall.BOOKS, GhostCounter.ASK), "书摊问价不成");
            int ask = s.offer();
            r.expect(s.act(Stall.BOOKS, GhostCounter.CUT_SMALL) && s.offer() == ask, "咬死的书贩让了价");
            s.greet(Stall.BOOKS);
            s.act(Stall.BOOKS, GhostCounter.LOOK);
            int hidden = s.lot();
            s.act(Stall.BOOKS, GhostCounter.ASK);
            r.expect(s.act(Stall.BOOKS, GhostCounter.CUT_BIG) && s.lot() == -1, "压三成书贩没收货");
            for (int page = 0; page < s.wares(Stall.BOOKS).size() + 1; page++) {
                s.act(Stall.BOOKS, GhostCounter.NEXT);
                r.expect(s.lot() != hidden, "收起不卖的书又摆给他看");
            }
            r.expect(s.wares(Stall.BOOKS).stream().anyMatch(w -> w.lot() == hidden), "收货不卖却把书丢了");

            s.greet(Stall.MEDICINE);
            r.expect(s.act(Stall.MEDICINE, GhostCounter.LOOK) && s.act(Stall.MEDICINE, GhostCounter.ASK),
                    "药摊问价不成");
            int price = s.offer();
            int counter = Math.max(1, Math.round(price * 95 / 100F));
            r.expect(s.act(Stall.MEDICINE, GhostCounter.CUT_SMALL) && s.offer() == counter, "药婆压一成没还半成");
            r.expect(s.act(Stall.MEDICINE, GhostCounter.PUSH) && s.offer() == counter, "药婆再压又让了");
            int lot = s.lot();
            long before = wallet(p);
            r.expect(s.act(Stall.MEDICINE, GhostCounter.PAY) && !holds(p, s, Stall.MEDICINE, lot)
                    && wallet(p) == before && !s.record().getBought(), "钱不够也成交了");
            r.expect(s.lot() == lot && s.wares(Stall.MEDICINE).stream().anyMatch(w -> w.lot() == lot),
                    "钱不够货就不留了");
            purse(p, counter);
            r.expect(s.act(Stall.MEDICINE, GhostCounter.PAY) && holds(p, s, Stall.MEDICINE, lot)
                    && before + counter - wallet(p) == counter, "补够钱以后没成交");
        });
    }

    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:midnight")
    public void askingOriginsGetsTurnedAwayAtEveryStall(GameTestHelper test) {
        run(test, 7, MarketOutcome.ANY, r -> {
            var s = r.scene();
            s.greet(Stall.WARES);
            s.act(Stall.WARES, GhostCounter.LOOK);
            r.expect(s.act(Stall.WARES, GhostCounter.ORIGIN) && s.record().getShunned(), "问来路没被赶");
            for (var stall : s.site.stalls()) {
                s.greet(stall);
                r.expect(StoryChat.market.counter.step(r.player().getUUID()) == -1, "被赶以后 " + stall + " 还接");
            }
            r.expect(!s.act(Stall.MEDICINE, GhostCounter.LOOK), "被赶以后还能看货");
        });
    }

    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:midnight")
    public void askingNamesGetsTurnedAwayToo(GameTestHelper test) {
        run(test, 10, MarketOutcome.ANY, r -> {
            var s = r.scene();
            s.greet(Stall.BUYER);
            r.expect(s.act(Stall.BUYER, GhostCounter.NAME) && s.record().getShunned(), "问姓没被赶");
            s.greet(Stall.BOOKS);
            r.expect(!s.act(Stall.BOOKS, GhostCounter.LOOK), "问过姓还能看书");
        });
    }

    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:midnight")
    public void wareBeingHaggledIsHeldUntilTheAskerWalksAway(GameTestHelper test) {
        var other = StoryPlayer.join(test, UUID.randomUUID());
        run(test, 8, MarketOutcome.ANY, r -> {
            var s = r.scene();
            var p = r.player();
            try (other) {
                var guest = other.player();
                guest.setGameMode(GameType.SURVIVAL);
                s.store.ready(guest, "");
                // 开案要人在庙前：先站到摊前再请进来。
                var front = s.site.front(Stall.WARES);
                guest.teleportTo(front.getX() + 0.5, front.getY(), front.getZ() + 0.5);
                StoryChat.market.invite(guest, s.store.read(guest).orElseThrow(), s.site);
                r.expect(s.store.read(guest).orElseThrow().progress()
                        .containsMarketVisits(MidnightMarket.key(guest, s.site)), "旁人站在摊前也没开案");
                s.greet(Stall.WARES);
                s.act(Stall.WARES, GhostCounter.LOOK);
                s.act(Stall.WARES, GhostCounter.ASK);
                int held = s.lot();
                String key = MidnightMarket.key(guest, s.site);
                var visit = s.store.read(guest).orElseThrow().progress().getMarketVisitsOrThrow(key);
                var counter = StoryChat.market.counter;
                counter.greet(guest, key, visit, s.site, Stall.WARES);
                java.util.Set<Integer> seen = new java.util.HashSet<>();
                for (int page = 0; page <= s.wares(Stall.WARES).size(); page++) {
                    click(guest, s, page == 0 ? GhostCounter.LOOK : GhostCounter.NEXT);
                    seen.add(counter.lot(guest.getUUID()));
                }
                r.expect(!seen.contains(held), "别人在问价的货也摆给旁人看");
                r.expect(s.act(Stall.WARES, GhostCounter.LEAVE), "走开不成");
                seen.clear();
                for (int page = 0; page <= s.wares(Stall.WARES).size(); page++) {
                    click(guest, s, GhostCounter.NEXT);
                    seen.add(counter.lot(guest.getUUID()));
                }
                r.expect(seen.contains(held), "问价的人走开以后货没放回");
            }
        });
    }

    private static void click(ServerPlayer guest, MidnightScene s, int action) {
        var counter = StoryChat.market.counter;
        StoryChat.market.choose(guest, new StoryChat.Selection(MidnightMarket.key(guest, s.site),
                counter.step(guest.getUUID()), GhostCounter.option(Stall.WARES, action)));
    }

    /** 鬼市独有的 20 件（别的窗口做）按标签上架：测试包里用占位物品，旧物摊和旧书摊都能看到、问价、买下，全是脏货。 */
    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:midnight")
    public void exclusiveGoodsFromTagsAreListedAndSoldAsDirty(GameTestHelper test) {
        run(test, 11, MarketOutcome.ANY, r -> {
            var s = r.scene();
            var p = r.player();
            var markets = TempleMarkets.get(p.level());
            for (var pair : java.util.List.of(java.util.Map.entry(Stall.WARES, GhostGoods.Kind.CURIO),
                    java.util.Map.entry(Stall.BOOKS, GhostGoods.Kind.WRITING))) {
                var stall = pair.getKey();
                Optional<GhostGoods.Ware> found = Optional.empty();
                for (int night = 0; night < NIGHTS && found.isEmpty(); night++) {
                    found = s.wares(stall).stream().filter(w -> w.kind() == pair.getValue()).findFirst();
                    if (found.isEmpty()) {
                        markets.close(p.level(), s.site, Optional.empty());
                        s.clock(s.site.dawn() + MidnightMarket.MIDNIGHT);
                        s.site = markets.open(p, markets.site(s.altar));
                        r.expect(s.site != null, "次夜没开市");
                        StoryChat.market.invite(p, s.store.read(p).orElseThrow(), s.site);
                    }
                }
                var ware = found.orElseThrow(() -> new IllegalStateException(stall + " 四十夜没摆出独有货"));
                r.expect(ware.stack().is(stall == Stall.WARES ? GhostGoods.TEMPLE_WARES : GhostGoods.TEMPLE_BOOKS)
                        && ware.dirtyGoods() && ware.kind().tier == GhostGoods.Tier.RARE, "独有货不是标签里的稀货脏货");
                s.greet(stall);
                s.act(stall, GhostCounter.LOOK);
                for (int page = 0; s.lot() != ware.lot() && page < 4; page++) {
                    s.act(stall, GhostCounter.NEXT);
                }
                r.expect(s.lot() == ware.lot() && s.act(stall, GhostCounter.ASK) && s.offer() == ware.price(),
                        stall + " 独有货问价不成");
                purse(p, s.offer());
                r.expect(s.act(stall, GhostCounter.PAY) && holds(p, s, stall, ware.lot()), stall + " 独有货没买到");
            }
        });
    }

    // ---------- 黎明与动手 ----------

    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:midnight")
    public void dawnVoidsQuotesClearsCounterAndKeepsEditedYard(GameTestHelper test) {
        run(test, 3, MarketOutcome.ANY, r -> {
            var s = r.scene();
            var p = r.player();
            var level = p.level();
            var counter = s.site.yard(); // 玩家在前庭石板路上砌了一块金块
            level.setBlockAndUpdate(counter, Blocks.GOLD_BLOCK.defaultBlockState());
            s.greet(Stall.WARES);
            s.act(Stall.WARES, GhostCounter.LOOK);
            s.act(Stall.WARES, GhostCounter.ASK);
            int lot = s.lot();
            purse(p, s.offer());
            s.clock(s.site.dawn());
            r.expect(!s.act(Stall.WARES, GhostCounter.PAY) && !holds(p, s, Stall.WARES, lot)
                    && !s.record().getBought(), "黎明仍按旧报价卖货");
            TempleMarkets.get(level).tick(level);
            r.expect(!GhostWares.shown(level, s.site, Stall.WARES, lot), "散场了柜台上还摆着货");
            r.expect(s.site.actor(level, Stall.WARES) == null, "散场了摊主还在");
            r.expect(level.getBlockState(counter).is(Blocks.GOLD_BLOCK), "撤摊拆了玩家改建");
            r.expect(!TempleMarkets.room(p, s.site), "被占前庭仍判为可开市");
        });
    }

    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:midnight")
    public void attackClosesAllStallsAndRefusesOnlyStriker(GameTestHelper test) {
        var other = StoryPlayer.join(test, UUID.randomUUID());
        run(test, 2, MarketOutcome.ANY, r -> {
            var s = r.scene();
            var p = r.player();
            var level = p.level();
            var markets = TempleMarkets.get(level);
            var site = s.site;
            try (other) {
                var witness = other.player();
                witness.setGameMode(GameType.SURVIVAL);
                witness.setPos(p.position());
                s.store.ready(witness, "");
                var view = s.store.read(witness).orElseThrow();
                StoryChat.market.invite(witness, view, site);
                var witnessKey = MidnightMarket.key(witness, site);
                r.expect(s.store.read(witness).orElseThrow().progress().containsMarketVisits(witnessKey),
                        "同一夜市未接待第二位客人");
                s.approach(Stall.MEDICINE);
                var seller = site.actor(level, Stall.MEDICINE);
                r.expect("ghost_herbwife".equals(seller.getAttached(StorySkins.SKIN))
                        && "seal_receiver".equals(site.actor(level, Stall.BUYER).getAttached(StorySkins.SKIN)),
                        "鬼市摊主没穿自己的皮肤：" + seller.getAttached(StorySkins.SKIN));
                AttackEntityCallback.EVENT.invoker().interact(p, level, InteractionHand.MAIN_HAND, seller, null);
                var closed = markets.site(s.altar);
                r.expect(closed.phase() == TempleMarkets.Phase.CLOSED
                                && closed.banned().equals(java.util.List.of(p.getUUID())),
                        "没有只封动手者");
                for (var stall : site.stalls()) {
                    r.expect(site.actor(level, stall) == null, "散市仍有摊主：" + stall);
                }
                s.clock(site.dawn() + MidnightMarket.MIDNIGHT);
                StoryChat.market.tick(witness, s.store.read(witness).orElseThrow());
                var next = markets.open(witness, closed);
                r.expect(next != null, "次夜没有重开");
                StoryChat.market.invite(witness, s.store.read(witness).orElseThrow(), next);
                StoryChat.market.invite(p, s.store.read(p).orElseThrow(), next);
                var invited = s.store.read(witness).orElseThrow().progress();
                r.expect(invited.containsMarketVisits(MidnightMarket.key(witness, next))
                        && !s.store.read(p).orElseThrow().progress().containsMarketVisits(MidnightMarket.key(p, next)),
                        "次夜拒市误伤旁人或放行动手者");
            }
        });
    }

    // ---------- 脏货 ----------

    /** 找一夜：旧物摊上有一件脏货，买下会招来亡灵。先只开摊看货，不开案（开案会记逛完歇息）。 */
    private static Optional<Integer> hauntedNight(MidnightScene s, ServerPlayer p) {
        var markets = TempleMarkets.get(p.level());
        for (int night = 0; night < NIGHTS; night++) {
            var old = markets.site(s.altar);
            var site = markets.open(p, old);
            if (site == null) {
                throw new IllegalStateException("第 " + night + " 夜没开市：" + old.phase() + " dawn " + old.dawn()
                        + " clock " + p.level().getOverworldClockTime() + "：" + TempleMarkets.refusal);
            }
            s.site = site;
            String key = MidnightMarket.key(p, site);
            for (var ware : s.wares(Stall.WARES)) {
                int chance = switch (ware.dirty()) {
                    case GhostGoods.DIRTY_GRAVE -> GhostGoods.HAUNT_GRAVE;
                    case GhostGoods.DIRTY_PLAIN -> GhostGoods.HAUNT_PLAIN;
                    default -> 0;
                };
                var operation = GhostGoods.lotId(key, Stall.WARES, ware.lot());
                if (chance > 0 && RoadsideRules.roll(FallenCultivator.seed(p), operation.getLeastSignificantBits())
                        < chance) {
                    return Optional.of(ware.lot());
                }
            }
            markets.close(p.level(), site, Optional.empty());
            s.clock(site.dawn() + MidnightMarket.MIDNIGHT);
        }
        return Optional.empty();
    }

    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:midnight")
    public void dirtyWareFollowsItsWalkingOwnerAndRebinds(GameTestHelper test) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var p = owner.player();
        var prepared = new MidnightScene[1];
        var carried = new ItemStack[1];
        var sequence = PhysiqueGameTest.choose(test, owner, PhysiqueScene.ORDINARY);
        sequence.thenWaitUntil(() -> test.assertTrue(CrisisEncounters.current(p).isPresent(), "等待身体"))
                .thenExecute(() -> {
            var scene = new MidnightScene(p, REGION.east(SPACING * 4));
            prepared[0] = scene;
            scene.midnight(MarketOutcome.ANY);
            int lot;
            try {
                lot = hauntedNight(scene, p).orElseThrow(() -> new IllegalStateException("四十夜都没有会招亡灵的脏货"));
            } catch (RuntimeException failure) {
                test.fail(failure.getMessage());
                return;
            }
            StoryChat.market.invite(p, scene.store.read(p).orElseThrow(), scene.site);
            scene.greet(Stall.WARES);
            scene.act(Stall.WARES, GhostCounter.LOOK);
            for (int page = 0; scene.lot() != lot && page < 4; page++) {
                scene.act(Stall.WARES, GhostCounter.NEXT);
            }
            scene.act(Stall.WARES, GhostCounter.ASK);
            purse(p, scene.offer());
            scene.act(Stall.WARES, GhostCounter.PAY);
            test.assertTrue(scene.record().getBought() && scene.record().getCursed(), "买下的脏货没记夜访");
            var bag = p.getInventory();
            int slot = -1;
            for (int index = 0; index < bag.getContainerSize(); index++) {
                if (GhostGoods.ware(bag.getItem(index)).filter(w -> w.lot() == lot && w.dirtyGoods()).isPresent()) {
                    slot = index;
                }
            }
            test.assertTrue(slot >= 0, "脏货没到手");
            carried[0] = bag.removeItemNoUpdate(slot);
            scene.move(scene.site.yard().south(AWAY));
            scene.tick();
        }).thenIdle(SECOND).thenExecute(() -> {
            var s = prepared[0];
            step(s, p);
            test.assertTrue(s.record().getPursuit().isEmpty(), "空手夜行招了亡灵");
            p.getInventory().add(carried[0]);
        }).thenIdle(SECOND).thenExecute(() -> {
            var s = prepared[0];
            step(s, p);
            test.assertTrue(s.record().getPursuit().equals("PRESENT"), "实际携脏货夜行未见原版亡灵");
            reloadVisitor(test, s, owner);
            owner.close();
        }).thenSucceed();
    }

    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:midnight_walk")
    public void walkingIntoLegacyCourtyardUsesOriginalTemple(GameTestHelper test) {
        var owner = StoryPlayer.join(test, UUID.randomUUID());
        var p = owner.player();
        var prepared = new MidnightScene[1];
        long before = test.getLevel().getOverworldClockTime();
        test.startSequence().thenWaitUntil(() -> test.assertTrue(CrisisEncounters.current(p).isPresent(), "等未选出身身体"))
                .thenExecute(() -> {
                    var s = new MidnightScene(p, REGION.west(SPACING), MidnightScene.Source.LEGACY);
                    prepared[0] = s;
                    s.midnight(MarketOutcome.SILVER);
                    var level = p.level();
                    var marker = s.site.layout().origin();
                    level.setBlockAndUpdate(marker, Blocks.GOLD_BLOCK.defaultBlockState());
                    s.tick();
                    var site = TempleMarkets.get(level).site(s.altar);
                    test.assertTrue(site != null && site.phase() == TempleMarkets.Phase.CLOSED, "旧香案未登记或原地开场");
                }).thenIdle(SECOND).thenExecute(() -> {
                    try (owner) {
                        var s = prepared[0];
                        // 世界钟是各测试共用的，空等这一秒里别的夜市测试可能改过钟；这里重新拨回本夜子时。
                        s.midnight(MarketOutcome.SILVER);
                        s.move(p.blockPosition().east(1));
                        p.awardStat(Stats.WALK_ONE_CM, LoneStarRoad.CM);
                        s.tick();
                        s.site = TempleMarkets.get(p.level()).site(s.altar);
                        test.assertTrue(s.site.phase() == TempleMarkets.Phase.OPEN && !s.record().getClosed(),
                                "未选出身徒步进入前庭未获本夜邀请");
                        for (var stall : s.site.stalls()) {
                            test.assertTrue(s.site.actor(p.level(), stall) != null, "旧庙少了摊主：" + stall);
                        }
                        test.assertTrue(p.level().getBlockState(s.site.layout().origin()).is(Blocks.GOLD_BLOCK),
                                "重放荒庙覆盖了原址改建");
                    } finally {
                        test.setTime(before);
                    }
                }).thenSucceed();
    }

    private static void step(MidnightScene s, ServerPlayer p) {
        s.clock(s.site.dawn() - MidnightMarket.DAY + MidnightMarket.MIDNIGHT);
        s.move(p.blockPosition().east(1));
        p.awardStat(Stats.WALK_ONE_CM, LoneStarRoad.CM);
        s.tick();
    }

    private static void reloadVisitor(GameTestHelper test, MidnightScene s, StoryPlayer owner) {
        var player = owner.player();
        var level = player.level();
        var ticket = new MarketOrders(player, MidnightMarket.key(player, s.site), s.record()).ticket();
        var visitorId = UUID.nameUUIDFromBytes(
                (VISITOR_ID_PREFIX + ticket).getBytes(StandardCharsets.UTF_8));
        var visitor = level.getEntity(visitorId);
        test.assertTrue(visitor instanceof Zombie, "按夜访签未找到原版亡灵");
        if (!(visitor instanceof Zombie zombie)) {
            return;
        }
        var output = TagValueOutput.createWithContext(ProblemReporter.DISCARDING, level.registryAccess());
        zombie.saveWithoutId(output);
        zombie.remove(Entity.RemovalReason.UNLOADED_TO_CHUNK);
        s.tick();
        test.assertTrue(s.record().getPursuit().equals("SUSPENDED"), "卸载被剧情记作胜逃败");
        var loaded = EntityTypes.ZOMBIE.create(level, EntitySpawnReason.LOAD);
        loaded.load(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), output.buildResult()));
        test.assertTrue(level.addFreshEntity(loaded) && loaded.getUUID().equals(zombie.getUUID()), "未重载原实体");
        s.tick();
        test.assertTrue(NightVisits.status(player, ticket) == NightVisits.Status.PRESENT, "原订单未续夜访");
        loaded.kill(level);
        s.tick();
        test.assertTrue(s.record().getPursuit().equals("WON"), "剧情未记原签战果");
    }
}
