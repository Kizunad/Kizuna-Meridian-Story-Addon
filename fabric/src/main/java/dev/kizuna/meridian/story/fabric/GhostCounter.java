package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.currency.CurrencyMod;
import dev.kizuna.meridian.currency.CurrencyService;
import dev.kizuna.meridian.currency.TradeRejected;
import dev.kizuna.meridian.inventory.MobInventories;
import dev.kizuna.meridian.inventory.MobInventory;
import dev.kizuna.meridian.story.fabric.GhostGoods.Answer;
import dev.kizuna.meridian.story.fabric.GhostGoods.Cut;
import dev.kizuna.meridian.story.fabric.GhostGoods.Ware;
import dev.kizuna.meridian.story.fabric.TempleMarkets.Site;
import dev.kizuna.meridian.story.fabric.TempleMarkets.Stall;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.MarketVisit;
import dev.kizuna.meridian.story.server.RoadsideRules;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * 鬼市摊前的对话：买、卖、看货、讲价全在聊天对话框里，走剧情选项按钮和选项回显。
 *
 * <ol>
 *   <li>走近一座摊（或潜行右键摊主）：一句旁白加摊主一个动作，选项「看货」「走开」，埋一个坑「请教尊姓？」；</li>
 *   <li>「看货」：货一件件摆到柜台上，每件一句旁白，选项「问价」「看下一件」「走开」，埋一个坑「这东西哪来的？」；</li>
 *   <li>「问价」：袖里捏指报价，这件货先给他留着；</li>
 *   <li>袖里还价一到两轮：压三成、压一成、照价，摊主按脾气应或不应，太狠就收货不卖；</li>
 *   <li>买下：钱走 Currency 的真实账，钱不够摊主有反应；成交当面交货。</li>
 * </ol>
 * 收货人看玩家包里有什么，挑一件报价，付封银包、天亮验。问来路或问姓：当夜被赶，各摊都不接。
 *
 * <p>每人一份对话状态（只在内存里，重启后旧按钮作废）；货是共用的，有人在问价的那件先给他留着，走开或散场就放回。
 */
final class GhostCounter {
    static final int LOOK = 10;
    static final int NEXT = 11;
    static final int ASK = 12;
    static final int CUT_BIG = 13;
    static final int CUT_SMALL = 14;
    static final int PAY = 15;
    static final int PUSH = 16;
    static final int LEAVE = 17;
    static final int ORIGIN = 18;
    static final int NAME = 19;
    static final int SELL = 20;
    static final int STALL_BASE = 100;
    /** 走近摊前这么近就打招呼；离开这么远就算走开。 */
    private static final double GREET = 2.5;
    private static final double WANDER = 9;
    private static final AtomicLong STEPS = new AtomicLong(1);
    private static final int ONE_SILVER = 100;
    private static final int TEN = 10;

    /**
     * 收货人收什么、出几块碎银、给纸的几率（百分比）。越脏的货给纸的几率越高。包里有几样都收时，写在前面的先收：
     * 剧情赃物，再是猛兽身上的大件（来路清楚，给纸的几率低），再是珠宝金银；鳞片不够一份时单片收，排在最后。
     */
    enum Want {
        BEQUEST(6, 50), SECT_COPY(5, 60), INN_LOOT(5, 65), FOE_WEAPON(4, 55), TIGER_PELT(9, 15), TIGER_SKULL(7, 15),
        SERPENT_SCALES(6, 10), SERPENT_SPINE(3, 10), VALUABLE(3, 30), GOLD(2, 35), AMETHYST(2, 40),
        SERPENT_SCALE(1, 10);

        final int silver;
        final int paper;

        Want(int silver, int paper) {
            this.silver = silver;
            this.paper = paper;
        }

        String key() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    record Pick(Want want, ItemStack goods) { }

    private static final class Talk {
        final String visitKey;
        final Site site;
        final Stall stall;
        long step;
        int lot = -1;
        int ask;
        int offer;
        boolean countered;
        Pick pick;

        Talk(String visitKey, Site site, Stall stall) {
            this.visitKey = visitKey;
            this.site = site;
            this.stall = stall;
        }
    }

    private final MidnightMarket market;
    private final Map<UUID, Talk> talks = new HashMap<>();
    private final Map<String, UUID> holds = new HashMap<>();
    private final Map<UUID, Set<String>> refused = new HashMap<>();
    private final Map<UUID, Set<String>> greeted = new HashMap<>();

    GhostCounter(MidnightMarket market) {
        this.market = market;
    }

    static int option(Stall stall, int action) {
        return stall.ordinal() * STALL_BASE + action;
    }

    private static String lotKey(Site site, Stall stall, int lot) {
        return site.visit() + "/" + stall.name() + "/" + lot;
    }

    /** 这件货此刻有没有被别人留着。 */
    boolean heldByOther(ServerPlayer player, Site site, Stall stall, int lot) {
        var owner = holds.get(lotKey(site, stall, lot));
        return owner != null && !owner.equals(player.getUUID());
    }

    /** 放回这位客人留着的货，丢掉他的对话。 */
    void release(UUID player) {
        var talk = talks.remove(player);
        if (talk != null) {
            holds.values().removeIf(player::equals);
        }
    }

    void forget(UUID player) {
        release(player);
        refused.remove(player);
        greeted.remove(player);
    }

    /** 每秒看一眼：走近哪座摊就打招呼，走远了就算走开、放回留着的货。 */
    void tick(ServerPlayer player, String visitKey, MarketVisit visit, Site site) {
        var talk = talks.get(player.getUUID());
        if (talk != null && (!talk.visitKey.equals(visitKey)
                || !talk.site.front(talk.stall).closerThan(player.blockPosition(), WANDER))) {
            release(player.getUUID());
        }
        if (visit.getClosed() || visit.getShunned()) {
            return;
        }
        for (var stall : site.stalls()) {
            var front = site.front(stall);
            var keeper = site.actor(player.level(), stall);
            // 摊主还在走向摊位、或挨了打在反应：先不打招呼，也不记已打过，到了站好再说。
            if (keeper == null || !HumanoidVisitors.ready(keeper) || HumanoidReactions.busy(keeper)) {
                continue;
            }
            if (player.position().closerThan(net.minecraft.world.phys.Vec3.atBottomCenterOf(front), GREET)
                    && greeted.computeIfAbsent(player.getUUID(), ignored -> new HashSet<>())
                            .add(visitKey + "/" + stall.name())) {
                greet(player, visitKey, visit, site, stall);
                return;
            }
        }
    }

    /** 走近一座摊：一句旁白加摊主一个动作。 */
    void greet(ServerPlayer player, String visitKey, MarketVisit visit, Site site, Stall stall) {
        var actor = site.actor(player.level(), stall);
        if (actor == null || !HumanoidVisitors.ready(actor)) {
            return;
        }
        greeted.computeIfAbsent(player.getUUID(), ignored -> new HashSet<>()).add(visitKey + "/" + stall.name());
        if (visit.getShunned()) {
            say(player, "shunned");
            return;
        }
        if (stall == Stall.BUYER && visit.getSold()) {
            say(player, "buyer.done");
            return;
        }
        release(player.getUUID());
        var talk = new Talk(visitKey, site, stall);
        talks.put(player.getUUID(), talk);
        say(player, stall.key() + ".greet");
        StoryPoses.gesture(actor, stall);
        offer(player, talk, LOOK, LEAVE, NAME);
    }

    /** 一次点选：返回空表示已经自己发过回显和后续；返回原因表示这一步不成。 */
    Optional<Component> choose(ServerPlayer player, StoryChat.Selection choice, MarketVisit visit, Site site,
                               Mob actor) {
        var talk = talks.get(player.getUUID());
        int stallIndex = choice.option() / STALL_BASE;
        int action = choice.option() % STALL_BASE;
        if (talk == null || talk.step != choice.revision() || !talk.visitKey.equals(choice.nonce())
                || stallIndex >= Stall.values().length || talk.stall != Stall.values()[stallIndex]) {
            return Optional.of(talk == null ? StoryChat.changed() : StoryChat.replaced());
        }
        if (visit.getShunned()) {
            release(player.getUUID());
            return Optional.of(Component.translatable("screen.meridian_story.choice_unavailable"));
        }
        var stall = talk.stall;
        StoryChat.accepted(player, choice, label(stall, action), Component.empty());
        if (action != LEAVE && action != NAME && action != ORIGIN) {
            StoryPoses.gesture(actor, stall);
        }
        switch (action) {
            case LEAVE -> {
                release(player.getUUID());
                say(player, stall.key() + ".leave");
            }
            case NAME -> shun(player, talk, stall.key() + ".name_ask");
            case ORIGIN -> shun(player, talk, stall.key() + ".origin");
            case LOOK, NEXT -> {
                if (stall == Stall.BUYER) {
                    appraise(player, talk, visit, actor);
                } else {
                    browse(player, talk, actor, action == NEXT);
                }
            }
            case ASK -> ask(player, talk, actor);
            case CUT_BIG, CUT_SMALL -> haggle(player, talk, action == CUT_BIG ? Cut.BIG : Cut.SMALL);
            case PUSH -> push(player, talk);
            case PAY -> buy(player, talk, visit, actor);
            case SELL -> sell(player, talk, visit, actor);
            default -> {
                return Optional.of(Component.translatable("screen.meridian_story.choice_unavailable"));
            }
        }
        return Optional.of(Component.empty());
    }

    private void shun(ServerPlayer player, Talk talk, String line) {
        release(player.getUUID());
        say(player, line);
        market.shun(player, talk.visitKey);
    }

    // ---------- 售货摊 ----------

    private List<Ware> available(ServerPlayer player, Talk talk, Mob actor) {
        var mine = refused.getOrDefault(player.getUUID(), Set.of());
        var all = new ArrayList<Ware>();
        for (var ware : GhostGoods.listed(talk.site, talk.stall, actor)) {
            if (GhostGoods.voiced(ware.kind(), ware.stack()) && !heldByOther(player, talk.site, talk.stall, ware.lot())
                    && !mine.contains(lotKey(talk.site, talk.stall, ware.lot()))) {
                all.add(ware);
            }
        }
        return all;
    }

    private void browse(ServerPlayer player, Talk talk, Mob actor, boolean next) {
        holds.values().removeIf(player.getUUID()::equals);
        var wares = available(player, talk, actor);
        if (wares.isEmpty()) {
            talk.lot = -1;
            say(player, talk.stall.key() + ".empty");
            offer(player, talk, LEAVE);
            return;
        }
        Ware shown = wares.getFirst();
        if (next && talk.lot >= 0) {
            shown = wares.stream().filter(w -> w.lot() > talk.lot).findFirst().orElse(wares.getFirst());
            if (shown.lot() == talk.lot) {
                say(player, talk.stall.key() + ".last");
            }
        }
        talk.lot = shown.lot();
        talk.countered = false;
        GhostWares.show(player.level(), talk.site, talk.stall, shown.lot(), shown.stack());
        say(player, GhostGoods.line(shown), shown.stack().getHoverName());
        if (shown.dirtyGoods()) {
            say(player, "stain");
        }
        offer(player, talk, ASK, NEXT, ORIGIN, LEAVE);
    }

    private Optional<Ware> current(ServerPlayer player, Talk talk, Mob actor) {
        return GhostGoods.listed(talk.site, talk.stall, actor).stream().filter(w -> w.lot() == talk.lot).findFirst();
    }

    private void ask(ServerPlayer player, Talk talk, Mob actor) {
        var ware = current(player, talk, actor);
        if (ware.isEmpty() || heldByOther(player, talk.site, talk.stall, talk.lot)) {
            say(player, talk.stall.key() + ".held");
            offer(player, talk, NEXT, LEAVE);
            return;
        }
        holds.put(lotKey(talk.site, talk.stall, talk.lot), player.getUUID());
        talk.ask = ware.get().price();
        talk.offer = talk.ask;
        talk.countered = false;
        say(player, talk.stall.key() + ".quote", sleeve(talk.ask));
        offer(player, talk, CUT_BIG, CUT_SMALL, PAY, ORIGIN, LEAVE);
        cost(player, "ask.cost", talk.ask);
    }

    private void haggle(ServerPlayer player, Talk talk, Cut cut) {
        if (talk.lot < 0 || talk.ask <= 0 || talk.countered || talk.offer != talk.ask) {
            say(player, talk.stall.key() + ".no");
            offer(player, talk, PAY, NEXT, LEAVE);
            return;
        }
        var reply = talk.stall.temper.first(cut);
        talk.offer = reply.price(talk.ask);
        respond(player, talk, reply.answer());
    }

    private void push(ServerPlayer player, Talk talk) {
        if (!talk.countered) {
            say(player, talk.stall.key() + ".no");
            offer(player, talk, PAY, NEXT, LEAVE);
            return;
        }
        var answer = talk.stall.temper.second();
        say(player, talk.stall.key() + ".push");
        if (answer == Answer.REFUSE) {
            refuse(player, talk);
        } else {
            offer(player, talk, PAY, LEAVE);
            cost(player, "offer.cost", talk.offer);
        }
    }

    private void respond(ServerPlayer player, Talk talk, Answer answer) {
        String stall = talk.stall.key();
        switch (answer) {
            case YES -> {
                say(player, stall + ".yes", sleeve(talk.offer));
                offer(player, talk, PAY, LEAVE);
                cost(player, "offer.cost", talk.offer);
            }
            case COUNTER -> {
                talk.countered = true;
                say(player, stall + ".counter", sleeve(talk.offer));
                offer(player, talk, PAY, PUSH, LEAVE);
                cost(player, "offer.cost", talk.offer);
            }
            case NO -> {
                say(player, stall + ".no");
                offer(player, talk, PAY, NEXT, LEAVE);
                cost(player, "ask.cost", talk.offer);
            }
            case REFUSE -> {
                say(player, stall + ".refuse");
                refuse(player, talk);
            }
        }
    }

    /** 还价太狠：这件货今夜不卖给他，摊主收起来；别人照样能买。 */
    private void refuse(ServerPlayer player, Talk talk) {
        refused.computeIfAbsent(player.getUUID(), ignored -> new HashSet<>())
                .add(lotKey(talk.site, talk.stall, talk.lot));
        holds.values().removeIf(player.getUUID()::equals);
        talk.lot = -1;
        talk.ask = 0;
        offer(player, talk, NEXT, LEAVE);
    }

    private void buy(ServerPlayer player, Talk talk, MarketVisit visit, Mob actor) {
        var ware = current(player, talk, actor);
        if (ware.isEmpty() || talk.offer <= 0 || !player.getUUID().equals(holds.get(
                lotKey(talk.site, talk.stall, talk.lot)))) {
            say(player, talk.stall.key() + ".held");
            offer(player, talk, NEXT, LEAVE);
            return;
        }
        var money = CurrencyService.get(player.level().getServer());
        var operation = GhostGoods.lotId(talk.visitKey, talk.stall, talk.lot);
        // 先在摊主背囊里抹掉买卖标记再结账，到手的就是干净的；没成交就把标记放回去。
        var goods = GhostGoods.sold(ware.get());
        int slot = swap(actor, ware.get().stack(), goods);
        try {
            var quote = money.quote(money.player(player), money.merchant(actor), ScenePurse.copper(talk.offer), goods);
            money.settle(operation, quote);
        } catch (TradeRejected rejected) {
            MobInventories.open(actor).exchange(slot, ware.get().stack().copy());
            if (rejected.reason() == TradeRejected.Reason.FUNDS) {
                say(player, talk.stall.key() + ".broke");
                offer(player, talk, PAY, NEXT, LEAVE);
                cost(player, "offer.cost", talk.offer);
            } else {
                player.sendSystemMessage(MarketOrders.text("unavailable").withStyle(ChatFormatting.GRAY));
                offer(player, talk, PAY, NEXT, LEAVE);
            }
            return;
        }
        holds.remove(lotKey(talk.site, talk.stall, talk.lot));
        GhostWares.remove(player.level(), talk.site, talk.stall, talk.lot);
        int chance = switch (ware.get().dirty()) {
            case GhostGoods.DIRTY_GRAVE -> GhostGoods.HAUNT_GRAVE;
            case GhostGoods.DIRTY_PLAIN -> GhostGoods.HAUNT_PLAIN;
            default -> 0;
        };
        boolean haunted = chance > 0 && RoadsideRules.roll(FallenCultivator.seed(player),
                operation.getLeastSignificantBits()) < chance;
        market.bought(player, talk.visitKey, haunted);
        say(player, talk.stall.key() + ".sold");
        talk.lot = -1;
        talk.ask = 0;
        offer(player, talk, NEXT, LEAVE);
    }

    /** 把摊主背囊里的这一件换成另一个样子，返回它在第几格。 */
    private static int swap(Mob actor, ItemStack from, ItemStack to) {
        var bag = MobInventories.open(actor);
        for (int slot = 0; slot < MobInventory.SIZE; slot++) {
            if (ItemStack.matches(bag.peek(slot), from)) {
                bag.exchange(slot, to.copy());
                return slot;
            }
        }
        throw new IllegalStateException("摊主背囊里没有正在卖的 " + from);
    }

    // ---------- 收货人 ----------

    /** 看玩家包里有什么，挑一件：最好是剧情赃物。认不出来历的兵器不收。 */
    static Optional<Pick> pick(ServerPlayer player) {
        var bag = player.getInventory();
        Pick best = null;
        for (int slot = 0; slot < Inventory.INVENTORY_SIZE; slot++) {
            var stack = bag.getItem(slot);
            var want = want(stack);
            if (want.isEmpty() || best != null && best.want().ordinal() <= want.get().ordinal()) {
                continue;
            }
            int count = switch (want.get()) {
                case INN_LOOT -> stack.getCount();
                case GOLD -> stack.is(Items.GOLD_NUGGET) ? NUGGETS : 1;
                case SERPENT_SCALES -> SCALES;
                default -> 1;
            };
            if (stack.getCount() >= count) {
                best = new Pick(want.get(), stack.copyWithCount(count));
            }
        }
        return Optional.ofNullable(best);
    }

    private static final int NUGGETS = 9;
    /** 玄蛇鳞一片一百二十文，封包里只装整块碎银：五片一份，正好六块。 */
    static final int SCALES = 5;
    private static final String BEASTS = "meridian_wild_beasts";

    /** 猛兽身上的四样大件；鳞片够不够一份，价不同。 */
    private static Optional<Want> beast(ItemStack stack) {
        var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        if (!id.getNamespace().equals(BEASTS)) {
            return Optional.empty();
        }
        return switch (id.getPath()) {
            case "white_brow_pelt" -> Optional.of(Want.TIGER_PELT);
            case "white_brow_skull" -> Optional.of(Want.TIGER_SKULL);
            case "dark_serpent_spine" -> Optional.of(Want.SERPENT_SPINE);
            case "dark_serpent_scale" -> Optional.of(
                    stack.getCount() >= SCALES ? Want.SERPENT_SCALES : Want.SERPENT_SCALE);
            default -> Optional.empty();
        };
    }

    /** 收货人开市时身上至少有这么多块碎银，最贵的一样也付得起。 */
    static void fund(Mob buyer) {
        int cash = CurrencyService.get(buyer.level().getServer()).merchant(buyer).contents().stream()
                .filter(GhostCounter::fragment).mapToInt(ItemStack::getCount).sum();
        int most = Arrays.stream(Want.values()).mapToInt(want -> want.silver).max().orElseThrow();
        if (cash < most) {
            MobInventories.open(buyer).insert(
                    new ItemStack(BuiltInRegistries.ITEM.getValue(MarketOrders.FRAGMENT), most - cash));
        }
    }

    private static boolean fragment(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).equals(MarketOrders.FRAGMENT);
    }

    static Optional<Want> want(ItemStack stack) {
        if (stack.isEmpty()) {
            return Optional.empty();
        }
        if (bequest(stack).isPresent()) {
            return Optional.of(Want.BEQUEST);
        }
        if (SectItems.pupil(stack).isPresent()) {
            return Optional.of(Want.SECT_COPY);
        }
        if (StolenGoods.inn(stack)) {
            return Optional.of(Want.INN_LOOT);
        }
        if (StolenGoods.foe(stack)) {
            return Optional.of(Want.FOE_WEAPON);
        }
        // 别的带剧情数据的东西（信物、绑定的卷、封包、鬼市自己的货）一律不收。
        if (stack.has(DataComponents.CUSTOM_DATA)) {
            return Optional.empty();
        }
        var beast = beast(stack);
        if (beast.isPresent()) {
            return beast;
        }
        if (stack.is(Items.DIAMOND) || stack.is(Items.EMERALD) || stack.is(Items.ENCHANTED_BOOK)) {
            return Optional.of(Want.VALUABLE);
        }
        if (stack.is(Items.GOLD_INGOT) || stack.is(Items.GOLD_NUGGET)) {
            return Optional.of(Want.GOLD);
        }
        if (stack.is(Items.AMETHYST_SHARD)) {
            return Optional.of(Want.AMETHYST);
        }
        return Optional.empty();
    }

    /** 老人托付的玉佩、老人的行李：认出是哪一案的（用户 12-03：鬼市收，开价高，卖了按背约收场）。 */
    static Optional<String> bequest(ItemStack stack) {
        if (!stack.is(GraveItems.OLD_JADE) && !stack.is(Items.BUNDLE)) {
            return Optional.empty();
        }
        var data = stack.get(DataComponents.CUSTOM_DATA);
        String actor = data == null ? "" : data.copyTag().getStringOr("bequest", "");
        return actor.isEmpty() ? Optional.empty() : Optional.of(actor);
    }

    private void appraise(ServerPlayer player, Talk talk, MarketVisit visit, Mob actor) {
        if (visit.getSold()) {
            say(player, "buyer.done");
            release(player.getUUID());
            return;
        }
        var pick = pick(player);
        if (pick.isEmpty()) {
            say(player, "buyer.nothing");
            offer(player, talk, LEAVE, NAME);
            return;
        }
        var money = CurrencyService.get(player.level().getServer());
        int cash = money.merchant(actor).contents().stream()
                .filter(GhostCounter::fragment).mapToInt(ItemStack::getCount).sum();
        int silver = Math.min(pick.get().want().silver, cash);
        if (silver <= 0) {
            say(player, "buyer.poor");
            offer(player, talk, LEAVE);
            return;
        }
        var id = TempleMarkets.id(talk.visitKey + "/paper/" + pick.get().want().name());
        boolean paper = RoadsideRules.roll(FallenCultivator.seed(player), id.getLeastSignificantBits())
                < pick.get().want().paper;
        if (!market.quoteParcel(player, talk.visitKey, silver, paper)) {
            player.sendSystemMessage(Component.translatable("screen.meridian_story.choice_unavailable")
                    .withStyle(ChatFormatting.GRAY));
            return;
        }
        talk.pick = pick.get();
        say(player, "buyer.want." + pick.get().want().key(), pick.get().goods().getHoverName(),
                MarketOrders.text("silver_count", count(silver)));
        offer(player, talk, SELL, LEAVE, NAME);
        player.sendSystemMessage(MarketOrders.text("sell.cost", pick.get().goods().getHoverName(), silver)
                .withStyle(ChatFormatting.DARK_GRAY));
    }

    private void sell(ServerPlayer player, Talk talk, MarketVisit visit, Mob actor) {
        if (talk.pick == null || visit.getSold()) {
            say(player, "buyer.done");
            release(player.getUUID());
            return;
        }
        var orders = new MarketOrders(player, talk.visitKey, visit);
        try {
            orders.sell(actor, talk.pick.goods());
        } catch (TradeRejected rejected) {
            player.sendSystemMessage(MarketOrders.text("unavailable").withStyle(ChatFormatting.GRAY));
            offer(player, talk, LEAVE);
            return;
        }
        market.sold(player, talk.visitKey);
        release(player.getUUID());
        say(player, "sold");
        bequest(talk.pick.goods()).ifPresent(owner -> market.betray(player, owner));
        // 师门抄本流了出去：不管谁拿来卖的，账算在抄本写着的那名弟子头上。
        SectItems.pupil(talk.pick.goods()).ifPresent(owner ->
                StoryChat.wuxia.sect.copyLeaked(player.level().getServer(), owner));
    }

    // ---------- 文字与按钮 ----------

    private static final Map<Integer, String> LABELS = Map.ofEntries(Map.entry(LOOK, "look"),
            Map.entry(NEXT, "next"), Map.entry(ASK, "ask"), Map.entry(CUT_BIG, "cut_big"),
            Map.entry(CUT_SMALL, "cut_small"), Map.entry(PAY, "pay"), Map.entry(PUSH, "push"),
            Map.entry(LEAVE, "leave"), Map.entry(ORIGIN, "origin"), Map.entry(NAME, "name"), Map.entry(SELL, "sell"));

    private static String actName(Stall stall, int action) {
        String name = LABELS.getOrDefault(action, "leave");
        return stall == Stall.BUYER && action == LOOK ? name + ".buyer" : name;
    }

    static Component label(Stall stall, int action) {
        return MarketOrders.text("act." + actName(stall, action));
    }

    private static void say(ServerPlayer player, String key, Object... args) {
        player.sendSystemMessage(MarketOrders.text(key, args).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
    }

    private static void cost(ServerPlayer player, String key, int copper) {
        player.sendSystemMessage(MarketOrders.text(key, CurrencyMod.catalog().format(ScenePurse.copper(copper)))
                .withStyle(ChatFormatting.DARK_GRAY));
    }

    /** 新一组选项：旧按钮随之作废。 */
    private void offer(ServerPlayer player, Talk talk, int... actions) {
        talk.step = STEPS.incrementAndGet();
        var line = Component.empty();
        for (int index = 0; index < actions.length; index++) {
            int action = actions[index];
            var selection = new StoryChat.Selection(talk.visitKey, talk.step, option(talk.stall, action));
            var color = action == ORIGIN || action == NAME ? ChatFormatting.DARK_AQUA : ChatFormatting.GOLD;
            String name = actName(talk.stall, action);
            String hint = "act." + name + ".hint";
            var labelKey = MidnightMarket.KEY + "act." + name;
            if (index > 0) {
                line.append(" ");
            }
            line.append(StoryChat.button(labelKey, MarketOrders.text(hint), color, selection, MidnightMarket.ACTION));
        }
        player.sendSystemMessage(line);
    }

    /** 袖里捏指：几根指头是几块碎银，指节上掐几下是几十文，零头在掌心划一道。 */
    static Component sleeve(int copper) {
        var parts = new ArrayList<Component>();
        int silver = copper / ONE_SILVER;
        int tens = copper % ONE_SILVER / TEN;
        if (silver > 0) {
            parts.add(MarketOrders.text("sleeve.silver", count(silver)));
        }
        if (tens > 0) {
            parts.add(MarketOrders.text("sleeve.copper", count(tens)));
        }
        if (copper % TEN != 0) {
            parts.add(MarketOrders.text("sleeve.odd"));
        }
        MutableComponent joined = null;
        for (var part : parts) {
            joined = joined == null ? part.copy() : MarketOrders.text("sleeve.join", joined, part);
        }
        return joined == null ? MarketOrders.text("sleeve.odd") : joined;
    }

    static Component count(int value) {
        return value >= 1 && value <= 9 ? MarketOrders.text("count." + value)
                : Component.literal(Integer.toString(value));
    }

    /** 测试用：这位客人眼下这组按钮的序号、看着的件号、眼下的价；没在摊前说话时为 -1。 */
    long step(UUID player) {
        var talk = talks.get(player);
        return talk == null ? -1 : talk.step;
    }

    int lot(UUID player) {
        var talk = talks.get(player);
        return talk == null ? -1 : talk.lot;
    }

    int offer(UUID player) {
        var talk = talks.get(player);
        return talk == null ? -1 : talk.offer;
    }

    /** 散场时一并放回这座庙本夜留着的货。 */
    void dispersed(Site site) {
        String prefix = site.visit() + "/";
        holds.keySet().removeIf(key -> key.startsWith(prefix));
        talks.values().removeIf(talk -> talk.site.altar().equals(site.altar()));
    }
}
