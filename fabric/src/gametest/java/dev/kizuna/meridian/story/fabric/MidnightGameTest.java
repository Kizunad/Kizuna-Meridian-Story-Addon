package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.currency.CurrencyService;
import dev.kizuna.meridian.humanoid.fabric.CrisisEncounters;
import dev.kizuna.meridian.inventory.MobInventories;
import dev.kizuna.meridian.inventory.MobInventory;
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
import net.minecraft.core.component.DataComponents;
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
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.storage.TagValueInput;
import net.minecraft.world.level.storage.TagValueOutput;

/** 鬼市：摊前对话里看货、问价、袖里还价、买下，收货人挑货付封银包，问来路被赶，多人留货，黎明散场，动手拉黑。 */
public final class MidnightGameTest {
    private static final BlockPos REGION = new BlockPos(7856, 0, 7856);
    private static final int SPACING = 256;
    private static final int BEASTS_LANE = 20;
    private static final int STACK_LANE = 22;
    private static final int TIMEOUT = 600;
    private static final int AWAY = 16;
    private static final int SECOND = 20;
    /** 徒步那段在每秒的第几刻挪步：避开正式剧情刻采样的第 0 刻，挪步和采样不落在同一刻。 */
    private static final int WALK_PHASE = 7;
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
                        // 有的异常不带说明，光看类名找不到出处，堆栈留在日志里。
                        org.slf4j.LoggerFactory.getLogger(MidnightGameTest.class).error("鬼市用例出错", failure);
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

    /** 摊上眼下这一件。 */
    private static GhostGoods.Ware ware(MidnightScene s, Stall stall, int lot) {
        return s.wares(stall).stream().filter(w -> w.lot() == lot).findFirst()
                .orElseThrow(() -> new IllegalStateException(stall + " 没有第 " + lot + " 件"));
    }

    /** 身上有没有这件货成交后的样子：买卖标记都抹掉了的。 */
    static boolean holds(ServerPlayer player, GhostGoods.Ware ware) {
        var sold = GhostGoods.sold(ware);
        var bag = player.getInventory();
        for (int slot = 0; slot < bag.getContainerSize(); slot++) {
            if (ItemStack.isSameItemSameComponents(unnumbered(bag.getItem(slot)), sold)) {
                return true;
            }
        }
        return false;
    }

    /** 穿戴的东西一进玩家的包，背包仓就给它写一个独一份的编号；比对时去掉，其余组件照样要一模一样。 */
    private static ItemStack unnumbered(ItemStack stack) {
        var plain = stack.copy();
        CustomData.update(DataComponents.CUSTOM_DATA, plain, tag -> tag.remove("bs3d_wearable"));
        return plain;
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
            r.expect(seen.hearsay() == MarketSigns.Hearsay.SEEN && seen.direction().isPresent()
                    && seen.paces().equals(Optional.of("不足百步")), "有庙却没说方位和步数：" + seen);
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

    /** 借流浪商人身子的剧情人物夜里不喝隐身药水（走来、逃开的摊主会凭空不见）；原版商人照喝，牛奶谁都不拦。 */
    @GameTest
    public void dressedTradersNeverDrinkInvisibility(GameTestHelper test) {
        var plain = test.spawn(EntityTypes.WANDERING_TRADER, 2, 1, 2);
        var keeper = test.spawn(EntityTypes.WANDERING_TRADER, 5, 1, 5);
        plain.removeAttached(StorySkins.SKIN);
        StoryPoses.wear(keeper, Stall.MEDICINE);
        test.assertTrue(drinks(plain, Items.POTION), "原版流浪商人也不喝药水了");
        test.assertTrue(!drinks(keeper, Items.POTION), "摊主夜里还会喝隐身药水");
        test.assertTrue(drinks(keeper, Items.MILK_BUCKET), "摊主连牛奶也不喝了");
        test.succeed();
    }

    private static boolean drinks(net.minecraft.world.entity.Mob mob, net.minecraft.world.item.Item item) {
        return new net.minecraft.world.entity.ai.goal.UseItemGoal<>(mob, new ItemStack(item), null, any -> true).canUse();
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
                java.util.Map.entry(GhostGoods.TEMPLE_ARMS, GhostGoods.Kind.ARMS),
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

    /** 别的附属的货：标签和货单里写了名字的，中英文都要有自己的一句，且彼此不同。 */
    @GameTest
    public void everyBorrowedWareHasItsOwnLine(GameTestHelper test) {
        var mod = net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer("meridian_story").orElseThrow();
        var ids = new java.util.ArrayList<>(GhostGoods.ARMORS);
        for (var tag : java.util.List.of("temple_arms", "temple_relics")) {
            read(mod, "data/meridian_story/tags/item/ghost_market/" + tag + ".json").getAsJsonArray("values")
                    .forEach(value -> ids.add(value.getAsString()));
        }
        test.assertTrue(ids.size() == GhostGoods.ARMORS.size() + 20 + 12, "应有兵器 20 件、古物 12 件，现有货单：" + ids);
        // 货出自哪个附属，剧情仓就硬依赖哪个附属，名字也都登记着。
        var needs = mod.getMetadata().getDependencies().stream()
                .filter(need -> need.getKind() == net.fabricmc.loader.api.metadata.ModDependency.Kind.DEPENDS)
                .map(net.fabricmc.loader.api.metadata.ModDependency::getModId).collect(java.util.stream.Collectors.toSet());
        for (var id : ids) {
            var name = net.minecraft.resources.Identifier.parse(id);
            test.assertTrue(needs.contains(name.getNamespace()), "没硬依赖 " + name.getNamespace() + "：" + id);
            test.assertTrue(net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(name), "没有这件东西：" + id);
        }
        for (var name : java.util.List.of("zh_cn", "en_us")) {
            var lang = read(mod, "assets/meridian_story/lang/" + name + ".json");
            var said = new java.util.HashSet<String>();
            for (var id : ids) {
                var line = lang.get(MidnightMarket.KEY + "wares.goods." + id.replace(':', '.'));
                test.assertTrue(line != null && line.getAsString().contains("%s"), name + " 缺摆货台词：" + id);
                test.assertTrue(said.add(line.getAsString()), name + " 摆货台词重复：" + id);
            }
        }
        test.succeed();
    }

    private static com.google.gson.JsonObject read(net.fabricmc.loader.api.ModContainer mod, String path) {
        try (var in = java.nio.file.Files.newBufferedReader(mod.findPath(path).orElseThrow())) {
            return com.google.gson.JsonParser.parseReader(in).getAsJsonObject();
        } catch (java.io.IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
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

    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:midnight")
    public void buyerTakesBeastTrophiesAtFullPrice(GameTestHelper test) {
        run(test, BEASTS_LANE, MarketOutcome.ANY, r -> {
            var s = r.scene();
            var p = r.player();
            var bag = p.getInventory();
            bag.add(new ItemStack(Items.DIAMOND));
            wants(r, "dark_serpent_spine", 1, GhostCounter.Want.SERPENT_SPINE, 1);
            wants(r, "dark_serpent_scale", GhostCounter.SCALES + 2, GhostCounter.Want.SERPENT_SCALES,
                    GhostCounter.SCALES);
            wants(r, "white_brow_skull", 1, GhostCounter.Want.TIGER_SKULL, 1);
            wants(r, "white_brow_pelt", 1, GhostCounter.Want.TIGER_PELT, 1);
            s.greet(Stall.BUYER);
            r.expect(s.act(Stall.BUYER, GhostCounter.LOOK), "收货人没翻看行囊");
            r.expect(s.record().getSilverFragments() == GhostCounter.Want.TIGER_PELT.silver,
                    "虎王皮没开足价，只开了 " + s.record().getSilverFragments());
            r.expect(s.act(Stall.BUYER, GhostCounter.SELL) && s.record().getSold(), "虎王皮没卖成");
            r.expect(r.count(beast("white_brow_pelt", 1)) == 0, "虎王皮没交出去");
            bag.clearContent();
            bag.add(new ItemStack(Items.AMETHYST_SHARD));
            wants(r, "dark_serpent_scale", GhostCounter.SCALES - 1, GhostCounter.Want.AMETHYST, 1);
            bag.clearContent();
            wants(r, "dark_serpent_scale", GhostCounter.SCALES - 1, GhostCounter.Want.SERPENT_SCALE, 1);
        });
    }

    /** 包里添上这几件，收货人就该挑中 want，一次收 taken 件。 */
    private static void wants(Run r, String item, int count, GhostCounter.Want want, int taken) {
        r.player().getInventory().add(beast(item, count));
        var pick = GhostCounter.pick(r.player()).orElseThrow(() -> new IllegalStateException(item + " 没人收"));
        r.expect(pick.want() == want && pick.goods().getCount() == taken,
                "%s 该按 %s 收 %d 件，却按 %s 收 %d 件".formatted(item, want, taken, pick.want(), pick.goods().getCount()));
    }

    private static ItemStack beast(String item, int count) {
        var id = net.minecraft.resources.Identifier.fromNamespaceAndPath("meridian_wild_beasts", item);
        return new ItemStack(net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(id).orElseThrow(), count);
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
            var ware = ware(s, Stall.WARES, lot);
            r.expect(s.act(Stall.WARES, GhostCounter.PAY), "买下不成");
            r.expect(holds(p, ware), "货没到手");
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
            var ware = ware(s, Stall.MEDICINE, lot);
            long before = wallet(p);
            r.expect(s.act(Stall.MEDICINE, GhostCounter.PAY) && !holds(p, ware)
                    && wallet(p) == before && !s.record().getBought(), "钱不够也成交了");
            r.expect(s.lot() == lot && s.wares(Stall.MEDICINE).stream().anyMatch(w -> w.lot() == lot),
                    "钱不够货就不留了");
            purse(p, counter);
            r.expect(s.act(Stall.MEDICINE, GhostCounter.PAY) && holds(p, ware)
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
                    java.util.Map.entry(Stall.WARES, GhostGoods.Kind.ARMS),
                    java.util.Map.entry(Stall.BOOKS, GhostGoods.Kind.WRITING))) {
                var stall = pair.getKey();
                Optional<GhostGoods.Ware> found = Optional.empty();
                for (int night = 0; night < NIGHTS && found.isEmpty(); night++) {
                    found = s.wares(stall).stream().filter(w -> w.kind() == pair.getValue()).findFirst();
                    if (found.isEmpty()) {
                        // 没卖掉的货会留到下一夜，摊子一满就不再抽新货；清掉旧货，才真的是抽了四十夜。
                        clearWares(p, s, stall);
                        markets.close(p.level(), s.site, Optional.empty());
                        s.clock(s.site.dawn() + MidnightMarket.MIDNIGHT);
                        s.site = MidnightScene.open(p, markets.site(s.altar));
                        r.expect(s.site != null, "次夜没开市");
                    }
                }
                var ware = found.orElseThrow(() -> new IllegalStateException(stall + " 四十夜没摆出独有货"));
                // 换了夜，头一夜那案还开着、逛完还要歇七天，都会挡住新邀请；抹掉旧案，按头一回来客接。
                s.store.change(p, view -> view.progress().toBuilder().clearMarketVisits().setMarketRestUntil(0).build());
                s.move(s.site.yard());
                StoryChat.market.invite(p, s.store.read(p).orElseThrow(), s.site);
                r.expect(s.store.read(p).orElseThrow().progress()
                        .containsMarketVisits(MidnightMarket.key(p, s.site)), stall + " 换夜以后没接待");
                var tag = switch (ware.kind()) {
                    case CURIO -> GhostGoods.TEMPLE_WARES;
                    case ARMS -> GhostGoods.TEMPLE_ARMS;
                    default -> GhostGoods.TEMPLE_BOOKS;
                };
                r.expect(ware.kind() != GhostGoods.Kind.ARMS || ware.stack().isDamaged(), "收来的兵器没有磨损");
                r.expect(ware.stack().is(tag)
                        && ware.dirtyGoods() && ware.kind().tier == GhostGoods.Tier.RARE, "独有货不是标签里的稀货脏货");
                s.greet(stall);
                s.act(stall, GhostCounter.LOOK);
                for (int page = 0; s.lot() != ware.lot() && page < 4; page++) {
                    s.act(stall, GhostCounter.NEXT);
                }
                r.expect(s.lot() == ware.lot() && s.act(stall, GhostCounter.ASK) && s.offer() == ware.price(),
                        stall + " 独有货问价不成");
                purse(p, s.offer());
                r.expect(s.act(stall, GhostCounter.PAY) && holds(p, ware), stall + " 独有货没买到");
            }
        });
    }

    /** 同种货买两回，到手的和别处来的是一组；脏的只和脏的叠。身上不留摊位、件号、价钱。 */
    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:midnight")
    public void boughtGoodsStackWithTheSameGoodsFromElsewhere(GameTestHelper test) {
        run(test, STACK_LANE, MarketOutcome.ANY, r -> {
            var s = r.scene();
            var p = r.player();
            var bag = MobInventories.open(s.site.actor(p.level(), Stall.MEDICINE));
            for (int slot = 0; slot < MobInventory.SIZE; slot++) {
                if (GhostGoods.ware(bag.peek(slot)).isPresent()) {
                    bag.exchange(slot, ItemStack.EMPTY);
                }
            }
            for (int lot = 0; lot < 4; lot++) {
                var apple = new ItemStack(Items.GOLDEN_APPLE);
                GhostGoods.mark(apple, GhostGoods.ticket(s.site), Stall.MEDICINE, lot, GhostGoods.Kind.GOLDEN_APPLE,
                        300 + lot * 10, lot < 2 ? "" : GhostGoods.DIRTY_PLAIN);
                r.expect(bag.insert(apple) == 1, "摊主背囊放不下");
            }
            p.getInventory().add(new ItemStack(Items.GOLDEN_APPLE));
            s.greet(Stall.MEDICINE);
            for (int lot = 0; lot < 4; lot++) {
                r.expect(s.act(Stall.MEDICINE, GhostCounter.LOOK) && s.lot() == lot, "轮到的不是第 " + lot + " 件");
                r.expect(s.act(Stall.MEDICINE, GhostCounter.ASK), "问价不成");
                purse(p, s.offer());
                r.expect(s.act(Stall.MEDICINE, GhostCounter.PAY), "买下不成");
                r.expect(s.lot() == -1 && s.wares(Stall.MEDICINE).size() == 3 - lot, "第 " + lot + " 件没成交");
            }
            var apples = p.getInventory().getNonEquipmentItems().stream()
                    .filter(stack -> stack.is(Items.GOLDEN_APPLE)).toList();
            r.expect(apples.size() == 2, "金苹果没叠成干净、脏各一组：" + apples);
            for (var stack : apples) {
                r.expect(stack.getCount() == (GhostGoods.tainted(stack) ? 2 : 3), "叠的数目不对：" + apples);
                r.expect(GhostGoods.ware(stack).isEmpty() && GhostGoods.ticketOf(stack).isEmpty(), "买卖标记没抹掉");
            }
            r.expect(apples.stream().filter(GhostGoods::tainted).count() == 1, "脏货没留记号，或干净货带了记号");
        });
    }

    private static void clearWares(ServerPlayer player, MidnightScene s, Stall stall) {
        var bag = dev.kizuna.meridian.inventory.MobInventories.open(s.site.actor(player.level(), stall));
        for (int slot = 0; slot < dev.kizuna.meridian.inventory.MobInventory.SIZE; slot++) {
            if (GhostGoods.ware(bag.peek(slot)).filter(w -> w.stall() == stall).isPresent()) {
                bag.exchange(slot, ItemStack.EMPTY);
            }
        }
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
            var ware = ware(s, Stall.WARES, lot);
            purse(p, s.offer());
            s.clock(s.site.dawn());
            r.expect(!s.act(Stall.WARES, GhostCounter.PAY) && !holds(p, ware)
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
                var next = MidnightScene.open(witness, closed);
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

    /**
     * 用户 12-18：鬼市摊主能打死。动手照旧散市；死的那一摊空 3 夜（别的摊照开），之后来新摊主：新身份、新名字、
     * 群演池里的一张脸、不比原摊主的手势。摊上的货、身上的钱都不掉，杀人的记一笔。
     */
    @GameTest(maxTicks = TIMEOUT, environment = "meridian_story_test:midnight")
    public void slainKeeperLeavesTheStallEmptyThreeNightsThenANewFaceComes(GameTestHelper test) {
        run(test, 16, MarketOutcome.ANY, r -> {
            var s = r.scene();
            var p = r.player();
            var level = p.level();
            var markets = TempleMarkets.get(level);
            var site = s.site;
            s.approach(Stall.MEDICINE);
            var keeper = site.actor(level, Stall.MEDICINE);
            var first = keeper.getUUID();
            var where = keeper.position();
            AttackEntityCallback.EVENT.invoker().interact(p, level, InteractionHand.MAIN_HAND, keeper, null);
            keeper.invulnerableTime = 0;
            keeper.hurtServer(level, level.damageSources().playerAttack(p), 10_000F);
            r.expect(!keeper.isAlive(), "药婆挨了致命一下还活着");
            var after = markets.site(s.altar);
            r.expect(after.phase() == TempleMarkets.Phase.CLOSED, "动手没散市：" + after.phase());
            r.expect(after.generation(Stall.MEDICINE) == 1
                    && after.vacant().getOrDefault("medicine", 0L) == site.dawn() + 3L * MidnightMarket.DAY,
                    "死了的那一摊没记空 3 夜：" + after.vacant() + " / " + after.successors());
            r.expect(s.store.read(p).orElseThrow().progress().getWuxia()
                    .containsLedger("midnight/" + first + "/slain_keeper"), "没记杀摊主那一笔");
            var dropped = level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    new net.minecraft.world.phys.AABB(where, where).inflate(4)).stream().map(item -> item.getItem()).toList();
            r.expect(dropped.isEmpty(), "摊主死了掉了东西：" + dropped);
            for (int night = 1; night <= 4; night++) {
                s.clock(site.dawn() + (night - 1) * (long) MidnightMarket.DAY + MidnightMarket.MIDNIGHT);
                markets.tick(level);
                var before = markets.site(s.altar);
                r.expect(before.phase() == TempleMarkets.Phase.CLOSED, "第 " + night + " 夜前上一夜的市没收掉："
                        + before.phase() + " dawn " + before.dawn() + " 空摊 " + before.vacant());
                var next = MidnightScene.open(p, before);
                r.expect(next != null, "第 " + night + " 夜没开市：" + TempleMarkets.refusal);
                var medicine = next.actor(level, Stall.MEDICINE);
                r.expect(next.actor(level, Stall.WARES) != null, "第 " + night + " 夜别的摊也空了");
                if (night <= TempleMarkets.VACANT_NIGHTS) {
                    r.expect(medicine == null, "第 " + night + " 夜药摊就来了人");
                    continue;
                }
                r.expect(medicine != null && !medicine.getUUID().equals(first), "空满 3 夜没来新摊主");
                r.expect(medicine.entityTags().contains(TempleMarkets.SUCCESSOR)
                        && !"ghost_herbwife".equals(medicine.getAttached(StorySkins.SKIN)),
                        "新摊主穿了原摊主的脸：" + medicine.getAttached(StorySkins.SKIN));
                r.expect("old_woman".equals(medicine.getAttached(StorySkins.SKIN)),
                        "药摊的话里是「她」「老身」，新摊主的脸对不上：" + medicine.getAttached(StorySkins.SKIN));
                var name = medicine.getCustomName().getContents();
                r.expect(name instanceof net.minecraft.network.chat.contents.TranslatableContents t
                        && t.getKey().equals(MidnightMarket.KEY + "medicine.successor"), "新摊主没换名字：" + name);
            }
        });
    }

    // ---------- 逐人：登场没人看见、挨打散市（任务书 V012-G 三；用户 10:45：打一位整市散、四位都跑开、不消失） ----------

    /** 逐人四条自成一批：同批只有这四条，都拨到同一夜子时，不收别人的市；跑完不拨回钟。 */
    private static final String CAST_ENV = "meridian_story_test:midnight_cast";
    private static final int CAST_LANE = 40;
    /** 散市后几刻内每位摊主都要离动手的人远出这么多。 */
    private static final double SCATTERED = 2;
    /**
     * 散市后各人走开的时限：撤退每 20 刻定一次路。头一条路走不通（药摊柜台挡在背向香案那面，起跳够不上）时，
     * 下一步才认出没挪窝、换横着绕出棚的路，所以留两步定路，再走够一秒多。
     */
    private static final int SCATTER_TICKS = CastCheck.REACT_TICKS + 60;

    @GameTest(maxTicks = TIMEOUT, environment = CAST_ENV)
    public void castWaresKeeperStruckScattersTheMarket(GameTestHelper test) {
        cast(test, Stall.WARES, CAST_LANE);
    }

    @GameTest(maxTicks = TIMEOUT, environment = CAST_ENV)
    public void castBuyerStruckScattersTheMarket(GameTestHelper test) {
        cast(test, Stall.BUYER, CAST_LANE + 1);
    }

    @GameTest(maxTicks = TIMEOUT, environment = CAST_ENV)
    public void castBooksellerStruckScattersTheMarket(GameTestHelper test) {
        cast(test, Stall.BOOKS, CAST_LANE + 2);
    }

    @GameTest(maxTicks = TIMEOUT, environment = CAST_ENV)
    public void castHerbwifeStruckScattersTheMarket(GameTestHelper test) {
        cast(test, Stall.MEDICINE, CAST_LANE + 3);
    }

    private static void cast(GameTestHelper test, Stall struck, int lane) {
        CastCheck.watch();
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        var scene = new MidnightScene[1];
        var keepers = new java.util.LinkedHashMap<Stall, net.minecraft.world.entity.Mob>();
        var before = new java.util.HashMap<Stall, Double>();
        var spots = new java.util.HashMap<Stall, net.minecraft.world.phys.Vec3>();
        PhysiqueGameTest.choose(test, owner, PhysiqueScene.ORDINARY).thenWaitUntil(() ->
                test.assertTrue(CrisisEncounters.current(owner.player()).isPresent(), "等待身体"))
                .thenExecute(() -> {
                    var s = scene[0] = new MidnightScene(owner.player(), REGION.east(lane * SPACING));
                    // 和摊主走来那条一样：测试玩家的票带不动整座市的实体刻，没在刻的摊主落不了地、也寻不了路。
                    forceKeepers(owner.player().level(), s.altar, true);
                    s.midnight(MarketOutcome.ANY);
                    s.invite();
                })
                .thenWaitUntil(() -> {
                    var s = scene[0];
                    var level = owner.player().level();
                    for (var stall : s.site.stalls()) {
                        var keeper = s.site.actor(level, stall);
                        test.assertTrue(keeper != null && dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors.ready(keeper),
                                "等摊主到摊后：" + stall);
                    }
                })
                .thenExecute(() -> {
                    var s = scene[0];
                    var p = owner.player();
                    var level = p.level();
                    for (var stall : s.site.stalls()) {
                        var keeper = s.site.actor(level, stall);
                        keepers.put(stall, keeper);
                        CastCheck.spawnedUnseen(test, keeper, "鬼市摊主 " + stall);
                    }
                    s.approach(struck);
                    for (var entry : keepers.entrySet()) {
                        before.put(entry.getKey(), (double) entry.getValue().distanceTo(p));
                        spots.put(entry.getKey(), entry.getValue().position());
                    }
                    CastCheck.strike(p, keepers.get(struck));
                    // 走出视线够久的摊主按撤走的规矩消失，那算走了；只有还在人眼前时没了才算「当面消失」。
                    // 判「看得见」照撤走那边的口径：48 格内、有视线。每刻记下还在时最后一次是否被看着。
                    var seenWhenGone = new java.util.HashMap<Stall, Boolean>();
                    var lastSeen = new java.util.HashMap<Stall, Boolean>();
                    // 还在时最后一刻站在哪、离人多远：没了的要是走出原位、离人够远之后才没的（orch 12-18）。
                    var lastAt = new java.util.HashMap<Stall, net.minecraft.world.phys.Vec3>();
                    var lastGap = new java.util.HashMap<Stall, Double>();
                    test.onEachTick(() -> {
                        for (var entry : keepers.entrySet()) {
                            var keeper = entry.getValue();
                            if (keeper.isRemoved()) {
                                seenWhenGone.putIfAbsent(entry.getKey(), lastSeen.getOrDefault(entry.getKey(), true));
                            } else {
                                lastAt.put(entry.getKey(), keeper.position());
                                lastGap.put(entry.getKey(), keeper.level().players().stream().filter(pl -> !pl.isSpectator())
                                        .mapToDouble(pl -> pl.distanceTo(keeper)).min().orElse(Double.MAX_VALUE));
                                lastSeen.put(entry.getKey(), keeper.level().players().stream().anyMatch(pl -> !pl.isSpectator()
                                        && pl.distanceTo(keeper) <= 48 && pl.hasLineOfSight(keeper)));
                            }
                        }
                    });
                    test.runAfterDelay(SCATTER_TICKS, () -> {
                        // 四位一起报，便于看是谁没走开、是不是还在棚里贴墙。
                        var stuck = new java.util.ArrayList<String>();
                        for (var entry : keepers.entrySet()) {
                            var keeper = entry.getValue();
                            if (keeper.isRemoved() && keeper.getRemovalReason() == net.minecraft.world.entity.Entity.RemovalReason.DISCARDED) {
                                test.assertFalse(seenWhenGone.getOrDefault(entry.getKey(), lastSeen.getOrDefault(entry.getKey(), true)),
                                        "散市时摊主当着人的面没了：" + entry.getKey());
                                double walked = lastAt.getOrDefault(entry.getKey(), spots.get(entry.getKey()))
                                        .distanceTo(spots.get(entry.getKey()));
                                double gap = lastGap.getOrDefault(entry.getKey(), 0.0);
                                // 开始撤的地方和摊位差不了一两步（求饶、转身），留一格余量。
                                test.assertTrue(gap > dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors.GONE_GAP - 1
                                        && walked >= dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors.GONE_WALK - 1,
                                        String.format("散市时摊主没走远就没了：%s 离摊位 %.1f 格、离人 %.1f 格",
                                                entry.getKey(), walked, gap));
                                continue;
                            }
                            test.assertTrue(keeper.isAlive() && !keeper.isRemoved(), "散市时摊主当场没了：" + entry.getKey()
                                    + " " + keeper.getRemovalReason());
                            double now = keeper.distanceTo(p);
                            double moved = keeper.position().distanceTo(spots.get(entry.getKey()));
                            // 摊棚口朝着动手的人时，逃路先横着绕出棚再走远：几十刻里离人的直线距离未必涨，
                            // 但人已经离了原位在走——离开原位或离人更远，算跑开；两样都没有才是站着。
                            if (now < before.get(entry.getKey()) + SCATTERED && moved < SCATTERED) {
                                var at = keeper.level();
                                stuck.add(entry.getKey() + String.format(
                                        " %.1f -> %.1f 离原位 %.1f noAi=%s 撤=%s 寻路=%s 着地=%s 卡墙=%s 实体在动=%s 无重力=%s 骑乘=%s",
                                        before.get(entry.getKey()), now, moved, keeper.isNoAi(),
                                        dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors.withdrawing(keeper),
                                        keeper.getNavigation().isInProgress(), keeper.onGround(), keeper.isInWall(),
                                        ((net.minecraft.server.level.ServerLevel) at).isPositionEntityTicking(keeper.blockPosition()),
                                        keeper.isNoGravity(), keeper.isPassenger()));
                            }
                        }
                        forceKeepers(p.level(), scene[0].altar, false);
                        test.assertTrue(stuck.isEmpty(), "打了 " + struck + " 后没跑开：" + stuck);
                        owner.close();
                        test.succeed();
                    });
                });
    }

    // ---------- 摊主走来（orch 12-16：「生成后立刻取人」那一类） ----------

    private static final int KEEPERS_LANE = 30;
    private static final int KEEPERS_TIMEOUT = 2400;
    private static final int KEEPERS_LOAD = 4;

    /**
     * 摊位都在眼前时开市：摊主从看不见处走来。开市这一步不抛、不收市；一时请不齐就下一秒再请，已请到的不重摆货；
     * 摊主还在路上时潜行右键他只提示还在走、不接进鬼市；走到摊后照常能看货。
     */
    // 自成一批（环境不同的 GameTest 分批先后跑）：摊主走来要几分钟，同批别的鬼市测试会拨共用的世界钟，
    // 钟一出本市开市时辰，TempleMarkets.tick 当场收市（12-17 一遍里收成 CLOSED，看货被拒）。
    @GameTest(maxTicks = KEEPERS_TIMEOUT, environment = "meridian_story_test:midnight_keepers")
    public void marketKeepersWalkInBeforeTheyServe(GameTestHelper test) {
        var owner = StoryPlayer.join(test, StoryPlayer.offered(test, PhysiqueScene.ORDINARY));
        MidnightScene[] scene = {null};
        TempleMarkets.Site[] opened = {null};
        var stock = new java.util.EnumMap<Stall, Integer>(Stall.class);
        var problems = new java.util.ArrayList<String>();
        boolean[] walked = {false};
        long[] before = {0};
        PhysiqueGameTest.choose(test, owner, PhysiqueScene.ORDINARY).thenWaitUntil(() ->
                test.assertTrue(CrisisEncounters.current(owner.player()).isPresent(), "等待身体"))
                .thenExecute(() -> {
                    before[0] = test.getLevel().getOverworldClockTime();
                    var p = owner.player();
                    scene[0] = new MidnightScene(p, REGION.east(KEEPERS_LANE * SPACING));
                    scene[0].midnight(MarketOutcome.ANY);
                    forceKeepers(p.level(), scene[0].altar, true);
                    p.lookAt(net.minecraft.commands.arguments.EntityAnchorArgument.Anchor.EYES,
                            net.minecraft.world.phys.Vec3.atCenterOf(scene[0].altar));
                }).thenWaitUntil(() -> {
                    var p = owner.player();
                    var level = p.level();
                    var markets = TempleMarkets.get(level);
                    var site = markets.site(scene[0].altar);
                    if (opened[0] == null) {
                        try {
                            opened[0] = markets.open(p, site);
                        } catch (RuntimeException failure) {
                            problems.add("开市抛了：" + failure);
                            opened[0] = site;
                        }
                        if (opened[0] == null && markets.site(scene[0].altar).phase() != TempleMarkets.Phase.CLOSED) {
                            problems.add("请不齐摊主时把市收了：" + markets.site(scene[0].altar).phase());
                        }
                    }
                    boolean all = opened[0] != null;
                    if (all) {
                        // 正式流程里玩家走近时每秒补请一回（MidnightMarket.approach）；这里替它补。
                        TempleMarkets.fill(p, site);
                    }
                    var whereabouts = new StringBuilder();
                    for (var stall : site.stalls()) {
                        var found = level.getEntity(site.merchant(stall));
                        whereabouts.append(' ').append(stall).append('=').append(found == null ? "无"
                                : found.blockPosition() + (found instanceof net.minecraft.world.entity.Mob m
                                        && dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors.withdrawing(m) ? "撤" : "")
                                + dev.kizuna.meridian.humanoid.fabric.HumanoidApproaches.phase(site.merchant(stall)));
                    }
                    for (var stall : site.stalls()) {
                        if (!(level.getEntity(site.merchant(stall)) instanceof net.minecraft.world.entity.Mob keeper)) {
                            all = false;
                            continue;
                        }
                        int goods = dev.kizuna.meridian.inventory.MobInventories.open(keeper).snapshot().stream()
                                .mapToInt(ItemStack::getCount).sum();
                        if (keeper.entityTags().contains(TempleMarkets.TAG)
                                && stock.putIfAbsent(stall, goods) != null && stock.get(stall) != goods) {
                            problems.add(stall + " 重请时货变了：" + stock.get(stall) + " → " + goods);
                            stock.put(stall, goods);
                        }
                        if (!dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors.ready(keeper)) {
                            walked[0] = true;
                            all = false;
                            p.setShiftKeyDown(true);
                            var result = net.fabricmc.fabric.api.event.player.UseEntityCallback.EVENT.invoker()
                                    .interact(p, level, InteractionHand.MAIN_HAND, keeper, null);
                            p.setShiftKeyDown(false);
                            if (result != net.minecraft.world.InteractionResult.SUCCESS) {
                                problems.add(stall + " 在路上右键没被接住：" + result);
                            }
                            if (scene[0].store.read(p).orElseThrow().progress().getMarketVisitsCount() > 0) {
                                problems.add(stall + " 还在路上就把人接进了鬼市");
                            }
                        }
                    }
                    test.assertTrue(all || !problems.isEmpty(), "等摊主都走到摊后：" + whereabouts + "；"
                            + TempleMarkets.refusal);
                }).thenExecute(() -> {
                    var p = owner.player();
                    forceKeepers(p.level(), scene[0].altar, false);
                    if (!problems.isEmpty() || !walked[0]) {
                        test.setTime(before[0]);
                    }
                    test.assertTrue(problems.isEmpty(), String.join("；", problems));
                    test.assertTrue(walked[0], "摊位都在眼前，摊主却没有一位是走来的");
                }).thenExecute(() -> {
                    var p = owner.player();
                    var s = scene[0];
                    s.site = opened[0];
                    // 摊主走来要好几分钟，这期间别的鬼市测试会把共用的世界钟拨走（12-17 一遍里拨到 42000，
                    // invite 因不在开市时辰直接返回，record() 抛 IllegalArgumentException）。同一刻拨回本市那一夜再请。
                    // 正式路径：过了开市时辰（钟被拨走、天亮了）去潜行右键已到摊后的摊主，没有夜访记录也不能崩服，
                    // 不接进鬼市（orch 12-17 13:40）。
                    s.clock(s.site.dawn());
                    if (p.level().getEntity(s.site.merchant(Stall.BUYER)) instanceof net.minecraft.world.entity.Mob buyer) {
                        p.setShiftKeyDown(true);
                        var late = net.fabricmc.fabric.api.event.player.UseEntityCallback.EVENT.invoker()
                                .interact(p, p.level(), InteractionHand.MAIN_HAND, buyer, null);
                        p.setShiftKeyDown(false);
                        test.assertTrue(late == net.minecraft.world.InteractionResult.SUCCESS, "天亮后右键摊主没被接住：" + late);
                        test.assertTrue(!s.store.read(p).orElseThrow().progress()
                                .containsMarketVisits(MidnightMarket.key(p, s.site)), "天亮后右键摊主还是接进了鬼市");
                    } else {
                        test.fail("收货人不在场，测不了天亮后右键");
                    }
                    s.clock(s.site.dawn() - MidnightMarket.DAY + MidnightMarket.MIDNIGHT);
                    StoryChat.market.invite(p, s.store.read(p).orElseThrow(), s.site);
                    test.assertTrue(s.store.read(p).orElseThrow().progress()
                            .containsMarketVisits(MidnightMarket.key(p, s.site)), "摊主走到以后请不进鬼市");
                    s.greet(Stall.BUYER);
                    var reply = s.answer(Stall.BUYER, GhostCounter.LOOK);
                    if (reply.filter(MidnightScene::accepted).isEmpty()) {
                        var keeper = s.site.actor(p.level(), Stall.BUYER);
                        test.fail("摊主走到以后不能看货：回话 " + reply.map(net.minecraft.network.chat.Component::getString).orElse("无")
                                + "，钟 " + p.level().getOverworldClockTime() + " 本市天亮 " + s.site.dawn()
                                + "，市 " + TempleMarkets.get(p.level()).site(s.altar).phase()
                                + "，模式 " + p.gameMode.getGameModeForPlayer()
                                + (keeper == null ? "，收货人不在"
                                        : "，收货人 ready " + dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors.ready(keeper)
                                        + " busy " + dev.kizuna.meridian.humanoid.fabric.HumanoidReactions.busy(keeper)
                                        + " 相距 " + String.format("%.1f", Math.sqrt(p.distanceToSqr(keeper)))));
                    }
                    test.setTime(before[0]);
                }).thenSucceed();
    }

    private static void forceKeepers(net.minecraft.server.level.ServerLevel level, BlockPos altar, boolean forced) {
        for (int dx = -KEEPERS_LOAD; dx <= KEEPERS_LOAD; dx++) {
            for (int dz = -KEEPERS_LOAD; dz <= KEEPERS_LOAD; dz++) {
                level.setChunkForced((altar.getX() >> 4) + dx, (altar.getZ() >> 4) + dz, forced);
            }
        }
    }

    // ---------- 脏货 ----------

    /** 找一夜：旧物摊上有一件脏货，买下会招来亡灵。先只开摊看货，不开案（开案会记逛完歇息）。 */
    private static Optional<Integer> hauntedNight(MidnightScene s, ServerPlayer p) {
        var markets = TempleMarkets.get(p.level());
        for (int night = 0; night < NIGHTS; night++) {
            var old = markets.site(s.altar);
            var site = MidnightScene.open(p, old);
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
            // 没卖掉的货会留到下一夜占着摊子；清掉，才真的是看了四十夜的货。
            clearWares(p, s, Stall.WARES);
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
                if (GhostGoods.tainted(bag.getItem(index))) {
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

    @GameTest(maxTicks = KEEPERS_TIMEOUT, environment = "meridian_story_test:midnight_walk")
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
                }).thenWaitUntil(() -> {
                    // 徒步走进前庭：每秒挪一格、记一格的步数，交给正式的每秒剧情刻去认「在走路」、发本夜邀请。
                    // 不自己调 s.tick() 采样：行路要两次采样正好隔一秒，正式剧情刻按全服 tick 数每 20 刻也采一次、
                    // 会把用例自己那次覆盖掉，过不过就看用例起步那一刻落在全服节拍的哪一相（12-16 三棵树各挂一次的根因）。
                    // 本夜也由用例自己定：每刻拨回同一个子时，等待中别的系统挪了钟也不影响。
                    var s = prepared[0];
                    s.midnight(MarketOutcome.SILVER);
                    long now = p.level().getGameTime();
                    if (now % SECOND == WALK_PHASE) {
                        var yard = s.site.yard();
                        s.move(p.blockPosition().getX() > yard.getX() ? p.blockPosition().west() : p.blockPosition().east());
                        p.awardStat(Stats.WALK_ONE_CM, LoneStarRoad.CM);
                    }
                    var site = TempleMarkets.get(p.level()).site(s.altar);
                    boolean open = site != null && site.phase() == TempleMarkets.Phase.OPEN;
                    if (open) {
                        s.site = site; // 本夜的键随开市那一夜走，拿旧的 CLOSED 站点去查会查空
                    }
                    var visits = s.store.read(p).orElseThrow().progress().getMarketVisitsMap();
                    var key = open ? MidnightMarket.key(p, site) : null;
                    test.assertTrue(open && visits.containsKey(key) && !visits.get(key).getClosed(),
                            "未选出身徒步进入前庭未获本夜邀请：" + (site == null ? "无" : site.phase()) + "，"
                                    + TempleMarkets.refusal + "，在 " + p.blockPosition().toShortString());
                }).thenExecute(() -> {
                    try {
                        var s = prepared[0];
                        s.site = TempleMarkets.get(p.level()).site(s.altar);
                        test.assertTrue(p.level().getBlockState(s.site.layout().origin()).is(Blocks.GOLD_BLOCK),
                                "重放荒庙覆盖了原址改建");
                    } catch (AssertionError | RuntimeException failure) {
                        test.setTime(before);
                        owner.close();
                        throw failure;
                    }
                }).thenWaitUntil(() -> {
                    // 摊位在眼前的摊主从暗处走来，一时请不到的每秒补请（正式流程由 MidnightMarket.approach 补）。
                    var s = prepared[0];
                    s.site = TempleMarkets.get(p.level()).site(s.altar);
                    TempleMarkets.fill(p, s.site);
                    for (var stall : s.site.stalls()) {
                        test.assertTrue(s.site.actor(p.level(), stall) != null, "旧庙少了摊主：" + stall + "；"
                                + TempleMarkets.refusal);
                    }
                }).thenExecute(() -> {
                    test.setTime(before);
                    owner.close();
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
