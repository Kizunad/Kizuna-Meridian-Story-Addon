package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.brewing.fabric.BrewItemStacks;
import dev.kizuna.meridian.brewing.server.BrewKind;
import dev.kizuna.meridian.brewing.server.BrewQuality;
import dev.kizuna.meridian.brewing.server.BrewUse;
import dev.kizuna.meridian.inventory.MobInventories;
import dev.kizuna.meridian.inventory.MobInventory;
import dev.kizuna.meridian.story.fabric.TempleMarkets.Site;
import dev.kizuna.meridian.story.fabric.TempleMarkets.Stall;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.StructureTags;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MapItem;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.SuspiciousStewEffects;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.level.saveddata.maps.MapDecorationTypes;
import net.minecraft.world.level.saveddata.maps.MapItemSavedData;

/**
 * 鬼市的货单（orch 12-03 拟）：三座售货摊各卖一路货，每摊每夜从自己的货单里抽两到四件，多人共用余货。
 * 每件货在摊主背囊里是真实物品，自定义数据里记着本夜的签、摊、件号、种类、要价和是不是脏货；成交时全抹掉，
 * 和别处来的同种东西能叠在一起。脏货只留一个来路不正的记号，各件都一样，彼此能叠。
 *
 * <p>不卖剧情钥匙：别人路线上要用的信物、书信、凭据一律不进货单。鬼市独有的兵器、杂物、书和残本走物品标签，没有自己那句摆货台词的不上架。
 */
final class GhostGoods {
    static final String TICKET = "meridian_story_relic";
    static final String WARE = "meridian_story_ghost_ware";
    /** 卖出去的脏货身上只有这一个记号。 */
    static final String TAINTED = "meridian_story_tainted";
    private static final String STALL = "stall";
    private static final String LOT = "lot";
    private static final String KIND = "kind";
    private static final String PRICE = "price";
    private static final String DIRTY = "dirty";
    static final String DIRTY_PLAIN = "plain";
    static final String DIRTY_GRAVE = "grave";
    /** 不是必脏的货，有这么多成（百分比）是脏货。 */
    static final int DIRTY_CHANCE = 15;
    /** 脏货夜行时招来亡灵的几率：普通脏货、陪葬玉。 */
    static final int HAUNT_PLAIN = 60;
    static final int HAUNT_GRAVE = 100;
    private static final int MIN_STOCK = 2;
    private static final int STOCK_SPAN = 3;
    private static final int MAP_SEARCH_CHUNKS = 16;
    private static final int COPPER_STEP = 10;
    private static final long SALT = 0x6A09E667F3BCC909L;

    /** 价钱三档，单位铜钱（一碎银是一百文）。 */
    enum Tier {
        COMMON(20, 40), MIDDLE(100, 200), RARE(300, 600);

        final int low;
        final int high;

        Tier(int low, int high) {
            this.low = low;
            this.high = high;
        }

        /** 档内按十文一级抽一个底价。 */
        int base(RandomSource random) {
            return low + random.nextInt((high - low) / COPPER_STEP + 1) * COPPER_STEP;
        }
    }

    /** 摊主还价的脾气：成交价只由这里的规则定，玩家只挑档位。 */
    enum Temper {
        /** 爽快：压一成就应；压三成还一口；再压就收货。底价偏低。 */
        FRANK(90),
        /** 咬死不让：压一成不应；压三成收货。底价偏高。 */
        STUBBORN(110),
        /** 精明：压一成还一口；再压不应；压三成收货。 */
        SHREWD(100);

        final int markup;

        Temper(int markup) {
            this.markup = markup;
        }

        Reply first(Cut cut) {
            return switch (this) {
                case FRANK -> cut == Cut.SMALL ? new Reply(Answer.YES, Cut.SMALL.keep)
                        : new Reply(Answer.COUNTER, FRANK_COUNTER);
                case STUBBORN -> cut == Cut.SMALL ? new Reply(Answer.NO, FULL) : new Reply(Answer.REFUSE, FULL);
                case SHREWD -> cut == Cut.SMALL ? new Reply(Answer.COUNTER, SHREWD_COUNTER)
                        : new Reply(Answer.REFUSE, FULL);
            };
        }

        /** 摊主还了一口以后再压。 */
        Answer second() {
            return this == FRANK ? Answer.REFUSE : Answer.NO;
        }
    }

    private static final int FULL = 100;
    private static final int FRANK_COUNTER = 80;
    private static final int SHREWD_COUNTER = 95;

    enum Cut {
        BIG(70), SMALL(90);

        final int keep;

        Cut(int keep) {
            this.keep = keep;
        }
    }

    enum Answer { YES, COUNTER, NO, REFUSE }

    /** keep：成交价占要价的百分比。 */
    record Reply(Answer answer, int keep) {
        int price(int ask) {
            return Math.max(1, Math.round(ask * keep / (float) FULL));
        }
    }

    /** 货的种类：哪座摊卖、哪一档、在摊上抽到的分量、是不是必脏。 */
    enum Kind {
        SCROLL(Stall.BOOKS, Tier.MIDDLE, 5, false),
        RECIPE(Stall.BOOKS, Tier.MIDDLE, 4, false),
        MAP(Stall.BOOKS, Tier.RARE, 1, false),
        BAG(Stall.WARES, Tier.MIDDLE, 3, false),
        ARMOR(Stall.WARES, Tier.MIDDLE, 3, false),
        WEAPON(Stall.WARES, Tier.COMMON, 4, false),
        TOKEN(Stall.WARES, Tier.MIDDLE, 1, true),
        JADE(Stall.WARES, Tier.RARE, 1, true),
        /** 鬼市独有的装备、兵器、凶物，按市里的物品标签上架。 */
        CURIO(Stall.WARES, Tier.RARE, 2, true),
        /** 来路不正的官造兵器和少见的奇门兵器，按市里的物品标签上架，都是用旧了的。 */
        ARMS(Stall.WARES, Tier.RARE, 2, true),
        /** 墓里、古战场上起出来的旧物，按市里的物品标签上架。 */
        RELIC(Stall.WARES, Tier.MIDDLE, 2, true),
        BREW(Stall.MEDICINE, Tier.COMMON, 5, false),
        HERB(Stall.MEDICINE, Tier.COMMON, 3, false),
        STEW(Stall.MEDICINE, Tier.COMMON, 2, false),
        GOLDEN_APPLE(Stall.MEDICINE, Tier.RARE, 1, false),
        /** 鬼市独有的残本功法和可翻读的书籍，按市里的物品标签上架。 */
        WRITING(Stall.BOOKS, Tier.RARE, 2, true);

        final Stall stall;
        final Tier tier;
        final int weight;
        final boolean dirty;

        Kind(Stall stall, Tier tier, int weight, boolean dirty) {
            this.stall = stall;
            this.tier = tier;
            this.weight = weight;
            this.dirty = dirty;
        }

        String key() {
            return name().toLowerCase(java.util.Locale.ROOT);
        }
    }

    /** 一件上了摊的货。 */
    record Ware(Stall stall, int lot, Kind kind, int price, String dirty, ItemStack stack) {
        boolean dirtyGoods() {
            return !dirty.isEmpty();
        }
    }

    // 背包仓的收纳、穿搭仓的衣甲和酿造仓的药材，按物品 ID 取；三仓都是硬依赖。
    private static final List<String> BAGS = List.of("bs3d:gu_jia_bei_lou", "bs3d:xiu_kuang_bei_jia",
            "bs3d:za_pi_xing_nang", "bs3d:pi_nang_xiong_gua", "bs3d:herb_pouch", "bs3d:ore_sack", "bs3d:water_skin",
            "bs3d:moisture_guard", "bs3d:coin_box", "bs3d:ku_teng_yao_dai");
    static final List<String> ARMORS = List.of("bs3d_gear:can_bu_tou_jin", "bs3d_gear:cu_bu_bang_tui",
            "bs3d_gear:cu_bu_mian_jin", "bs3d_gear:cu_ma_dou_peng", "bs3d_gear:gu_pian_jian_jia",
            "bs3d_gear:ku_cao_guo_jiao", "bs3d_gear:pi_sheng_hu_wan", "bs3d_gear:shou_ya_xiang_lian",
            "bs3d_gear:xiu_pian_hu_mu", "bs3d_gear:mu_mian_ju", "bs3d_gear:hu_mian", "bs3d_gear:gui_mian",
            "bs3d_gear:yin_ban_mian", "bs3d_gear:nuo_mian", "bs3d_gear:tie_mian", "bs3d_gear:meng_mian_jin",
            "bs3d_gear:ye_xing_jin", "bs3d_gear:ye_xing_yi", "bs3d_gear:ye_xing_chan_wan", "bs3d_gear:ye_xing_xie");
    private static final List<String> WAR_ARMORS = List.of("bs3d_gear:war_helm", "bs3d_gear:war_chest",
            "bs3d_gear:war_legs", "bs3d_gear:war_cloak", "bs3d_gear:war_suit");
    private static final List<String> HERBS = List.of("meridian_brewing:dry_poppy",
            "meridian_brewing:poison_potato_slice", "meridian_brewing:dried_pufferfish");
    private static final List<Item> WEAPONS = List.of(Items.IRON_SWORD, Items.IRON_AXE, Items.STONE_SWORD,
            Items.STONE_AXE);
    private static final List<BrewKind> DRINKS = Arrays.stream(BrewKind.values())
            .filter(kind -> kind.uses().contains(BrewUse.DRINK)).toList();
    private static final Identifier RECIPE_KIND = Identifier.parse("meridian_brewing:recipe_kind");
    private static final Identifier RECIPE_ITEM = Identifier.parse("meridian_brewing:brew_recipe");
    private static final int ENCHANT_CHANCE = 20;
    private static final int ENCHANT_LEVEL = 12;
    private static final int SUPERIOR_CHANCE = 20;
    private static final int GOLDEN_SHARE = 1;
    private static final int STEW_SECONDS = 160;
    private static final int TICKS = 20;

    private GhostGoods() { }

    static RandomSource random(Site site, Stall stall, long salt) {
        var visit = site.visit();
        return RandomSource.create(visit.getMostSignificantBits() ^ visit.getLeastSignificantBits() * SALT
                ^ (stall.ordinal() + 1L) * salt);
    }

    /** 本夜这件货的签：同一庙同一夜相同。 */
    static String ticket(Site site) {
        return site.visit().toString();
    }

    static Optional<Ware> ware(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return Optional.empty();
        }
        var tag = data.copyTag();
        if (!(tag.get(WARE) instanceof CompoundTag ware)) {
            return Optional.empty();
        }
        Stall stall;
        Kind kind;
        try {
            stall = Stall.valueOf(ware.getStringOr(STALL, ""));
            kind = Kind.valueOf(ware.getStringOr(KIND, ""));
        } catch (IllegalArgumentException unknown) {
            return Optional.empty();
        }
        return Optional.of(new Ware(stall, ware.getIntOr(LOT, 0), kind, ware.getIntOr(PRICE, kind.tier.low),
                ware.getStringOr(DIRTY, ""), stack));
    }

    static String ticketOf(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data == null ? "" : data.copyTag().getStringOr(TICKET, "");
    }

    /** 摊上本夜还在卖的货（按件号排）。 */
    static List<Ware> listed(Site site, Stall stall, Mob seller) {
        if (seller == null) {
            return List.of();
        }
        var bag = MobInventories.open(seller);
        var ticket = ticket(site);
        var wares = new ArrayList<Ware>();
        for (int slot = 0; slot < MobInventory.SIZE; slot++) {
            var stack = bag.peek(slot);
            if (ticket.equals(ticketOf(stack))) {
                ware(stack).filter(w -> w.stall() == stall).ifPresent(wares::add);
            }
        }
        wares.sort(Comparator.comparingInt(Ware::lot));
        return wares;
    }

    /**
     * 开市时摆货：前几夜没卖掉的货仍是这个摊主的，换上本夜的签和件号；不够数再按货单抽，凑到本夜的件数。
     * 老版一夜一件的旧货（没有摊、件号记录）归旧物摊，按杂货价重新标上。
     */
    static boolean stock(ServerLevel level, Mob merchant, Site site, Stall stall) {
        var bag = MobInventories.open(merchant);
        var random = random(site, stall, 1);
        int target = MIN_STOCK + random.nextInt(STOCK_SPAN);
        String ticket = ticket(site);
        int lot = 0;
        for (int slot = 0; slot < MobInventory.SIZE && lot < target; slot++) {
            var item = bag.peek(slot);
            var data = item.get(DataComponents.CUSTOM_DATA);
            if (data == null || !data.copyTag().contains(TICKET)) {
                continue;
            }
            var old = ware(item);
            if (old.isPresent() && old.get().stall() != stall) {
                continue;
            }
            var kind = old.map(Ware::kind).orElse(stall == Stall.WARES ? Kind.WEAPON : null);
            if (kind == null || kind.stall != stall) {
                continue;
            }
            int price = old.map(Ware::price).orElseGet(() -> price(kind, stall, random));
            String dirty = old.map(Ware::dirty).orElse("");
            int index = lot++;
            mark(item, ticket, stall, index, kind, price, dirty);
            bag.exchange(slot, item);
        }
        boolean mapped = false;
        int attempts = 0;
        while (lot < target && attempts++ < target * 4) {
            var kind = draw(stall, random);
            if (kind == Kind.MAP && mapped) {
                continue;
            }
            var made = make(level, site, kind, random).filter(stack -> voiced(kind, stack));
            if (made.isEmpty()) {
                continue;
            }
            mapped |= kind == Kind.MAP;
            var item = made.get();
            String dirty = kind == Kind.JADE ? DIRTY_GRAVE
                    : kind.dirty || random.nextInt(100) < DIRTY_CHANCE ? DIRTY_PLAIN : "";
            mark(item, ticket, stall, lot, kind, price(kind, item, stall, random), dirty);
            // insert 会从来源扣数，先记下件数再比。
            int count = item.getCount();
            if (bag.insert(item) != count) {
                return lot > 0;
            }
            lot++;
        }
        return lot > 0;
    }

    /** 这件货成交后到客人手里的样子：买卖用的标记都抹掉，脏货留一个记号。 */
    static ItemStack sold(Ware ware) {
        var item = ware.stack().copy();
        CustomData.update(DataComponents.CUSTOM_DATA, item, tag -> {
            tag.remove(TICKET);
            tag.remove(WARE);
            if (ware.dirtyGoods()) {
                tag.putBoolean(TAINTED, true);
            }
        });
        return item;
    }

    static boolean tainted(ItemStack stack) {
        var data = stack.get(DataComponents.CUSTOM_DATA);
        return data != null && data.copyTag().getBooleanOr(TAINTED, false);
    }

    static void mark(ItemStack item, String ticket, Stall stall, int lot, Kind kind, int price, String dirty) {
        CustomData.update(DataComponents.CUSTOM_DATA, item, tag -> {
            tag.putString(TICKET, ticket);
            var ware = new CompoundTag();
            ware.putString(STALL, stall.name());
            ware.putInt(LOT, lot);
            ware.putString(KIND, kind.name());
            ware.putInt(PRICE, price);
            ware.putString(DIRTY, dirty);
            tag.put(WARE, ware);
        });
    }

    private static Kind draw(Stall stall, RandomSource random) {
        var pool = Arrays.stream(Kind.values()).filter(kind -> kind.stall == stall).toList();
        int total = pool.stream().mapToInt(kind -> kind.weight).sum();
        int pick = random.nextInt(total);
        for (var kind : pool) {
            pick -= kind.weight;
            if (pick < 0) {
                return kind;
            }
        }
        return pool.getLast();
    }

    private static int price(Kind kind, Stall stall, RandomSource random) {
        return price(kind.tier, stall, random);
    }

    private static int price(Kind kind, ItemStack item, Stall stall, RandomSource random) {
        var tier = kind.tier;
        // 档内的例外：附魔的旧兵器、上品成药是中货，战甲是稀货。
        if (kind == Kind.WEAPON && item.isEnchanted() || kind == Kind.BREW
                && BrewItemStacks.quality(item) == BrewQuality.SUPERIOR) {
            tier = Tier.MIDDLE;
        } else if (kind == Kind.ARMOR
                && WAR_ARMORS.contains(BuiltInRegistries.ITEM.getKey(item.getItem()).toString())) {
            tier = Tier.RARE;
        }
        return price(tier, stall, random);
    }

    private static int price(Tier tier, Stall stall, RandomSource random) {
        int base = tier.base(random) * stall.temper.markup / FULL;
        return Math.clamp(base, tier.low, tier.high);
    }

    private static Optional<ItemStack> optional(String id) {
        return BuiltInRegistries.ITEM.getOptional(Identifier.parse(id)).map(ItemStack::new);
    }

    private static <T> T pick(List<T> list, RandomSource random) {
        return list.get(random.nextInt(list.size()));
    }

    /** 庙会这一种鬼市独有货的标签；第三段多种鬼市各用各的标签，货不必每个市都全有。 */
    static final TagKey<Item> TEMPLE_WARES = TagKey.create(Registries.ITEM,
            Identifier.fromNamespaceAndPath("meridian_story", "ghost_market/temple_wares"));
    static final TagKey<Item> TEMPLE_ARMS = TagKey.create(Registries.ITEM,
            Identifier.fromNamespaceAndPath("meridian_story", "ghost_market/temple_arms"));
    static final TagKey<Item> TEMPLE_RELICS = TagKey.create(Registries.ITEM,
            Identifier.fromNamespaceAndPath("meridian_story", "ghost_market/temple_relics"));
    static final TagKey<Item> TEMPLE_BOOKS = TagKey.create(Registries.ITEM,
            Identifier.fromNamespaceAndPath("meridian_story", "ghost_market/temple_books"));

    private static Optional<ItemStack> exclusive(TagKey<Item> tag, RandomSource random) {
        var all = new ArrayList<Item>();
        BuiltInRegistries.ITEM.getTagOrEmpty(tag).forEach(holder -> all.add(holder.value()));
        return all.isEmpty() ? Optional.empty() : Optional.of(new ItemStack(all.get(random.nextInt(all.size()))));
    }

    /**
     * 摊主摆这件货时说的那一句的键（不带 {@code midnight.} 前缀）。用户 12-04：一件一句，不许一类货共用一句，
     * 所以按这件货本身定：物品 id、药的种类、药方的种类。
     */
    static String line(Kind kind, ItemStack stack) {
        var id = BuiltInRegistries.ITEM.getKey(stack.getItem());
        String item = id.getNamespace() + "." + id.getPath();
        String goods = kind.stall.key() + ".goods.";
        return goods + switch (kind) {
            case BAG, ARMOR, WEAPON, CURIO, ARMS, RELIC, WRITING -> item;
            case SCROLL -> "scroll." + item;
            case RECIPE -> "recipe." + recipeKind(stack);
            case BREW -> "brew." + BrewItemStacks.kind(stack).path();
            case HERB -> "herb." + id.getPath();
            default -> kind.key();
        };
    }

    static String line(Ware ware) {
        return line(ware.kind(), ware.stack());
    }

    /**
     * 这件货有没有自己的一句（用户 12-04：每样东西的台词单独写）；没有就不上架，免得摊主说出一类货共用的话或露出键名。
     * 不问服务端的 Language：专用服和 GameTest 服务端不一定载入各模组的语言文件。改成和客户端一样，把每个模组
     * {@code assets/<命名空间>/lang/zh_cn.json} 的键并在一起看——鬼市独有货是别的模组做的，它的摆货句可以写在它自己的语言文件里。
     */
    static boolean voiced(Kind kind, ItemStack stack) {
        return LINES.get().contains(MidnightMarket.KEY + line(kind, stack));
    }

    private static final java.util.function.Supplier<java.util.Set<String>> LINES =
            com.google.common.base.Suppliers.memoize(GhostGoods::lines);

    private static java.util.Set<String> lines() {
        var keys = new java.util.HashSet<String>();
        for (var mod : net.fabricmc.loader.api.FabricLoader.getInstance().getAllMods()) {
            for (var root : mod.getRootPaths()) {
                var assets = root.resolve("assets");
                if (!java.nio.file.Files.isDirectory(assets)) {
                    continue;
                }
                try (var spaces = java.nio.file.Files.list(assets)) {
                    for (var space : spaces.toList()) {
                        var lang = space.resolve("lang/zh_cn.json");
                        if (!java.nio.file.Files.isRegularFile(lang)) {
                            continue;
                        }
                        try (var in = java.nio.file.Files.newBufferedReader(lang, java.nio.charset.StandardCharsets.UTF_8)) {
                            keys.addAll(com.google.gson.JsonParser.parseReader(in).getAsJsonObject().keySet());
                        }
                    }
                } catch (java.io.IOException failure) {
                    throw new java.io.UncheckedIOException(failure);
                }
            }
        }
        if (keys.stream().noneMatch(key -> key.startsWith(MidnightMarket.KEY))) {
            throw new IllegalStateException("没找到 meridian_story 的 zh_cn.json 里的鬼市台词");
        }
        return java.util.Set.copyOf(keys);
    }

    @SuppressWarnings("unchecked")
    private static String recipeKind(ItemStack stack) {
        return BuiltInRegistries.DATA_COMPONENT_TYPE.getOptional(RECIPE_KIND)
                .map(type -> stack.get((DataComponentType<String>) type)).orElse("");
    }

    static Optional<ItemStack> make(ServerLevel level, Site site, Kind kind, RandomSource random) {
        return switch (kind) {
            case SCROLL -> Optional.of(new ItemStack(FallenCultivator.scroll(random.nextLong(), site.dawn())));
            case RECIPE -> recipe(random);
            case MAP -> map(level, site);
            case BAG -> optional(pick(BAGS, random));
            case ARMOR -> {
                var all = new ArrayList<>(ARMORS);
                all.addAll(WAR_ARMORS);
                yield optional(pick(all, random));
            }
            case WEAPON -> Optional.of(weapon(level, random));
            case TOKEN -> Optional.of(new ItemStack(GhostItems.TOKEN));
            case JADE -> Optional.of(new ItemStack(GhostItems.CICADA));
            case CURIO -> exclusive(TEMPLE_WARES, random);
            case ARMS -> exclusive(TEMPLE_ARMS, random).map(stack -> worn(stack, random));
            case RELIC -> exclusive(TEMPLE_RELICS, random);
            case WRITING -> exclusive(TEMPLE_BOOKS, random);
            case BREW -> {
                var quality = random.nextInt(100) < SUPERIOR_CHANCE ? BrewQuality.SUPERIOR : BrewQuality.COMMON;
                yield Optional.of(BrewItemStacks.create(pick(DRINKS, random), quality, BrewUse.DRINK));
            }
            case HERB -> optional(pick(HERBS, random)).map(stack -> stack.copyWithCount(1 + random.nextInt(3)));
            case STEW -> Optional.of(stew(random));
            case GOLDEN_APPLE -> Optional.of(new ItemStack(Items.GOLDEN_APPLE, GOLDEN_SHARE));
        };
    }

    @SuppressWarnings("unchecked")
    private static Optional<ItemStack> recipe(RandomSource random) {
        var item = BuiltInRegistries.ITEM.getOptional(RECIPE_ITEM);
        var type = BuiltInRegistries.DATA_COMPONENT_TYPE.getOptional(RECIPE_KIND);
        if (item.isEmpty() || type.isEmpty()) {
            return Optional.empty();
        }
        var stack = new ItemStack(item.get());
        stack.set((DataComponentType<String>) type.get(), pick(List.of(BrewKind.values()), random).path());
        return Optional.of(stack);
    }

    /** 来路不明的图：原版藏宝图，标着离庙最近的埋藏点；附近找不到就不上这张。 */
    private static Optional<ItemStack> map(ServerLevel level, Site site) {
        var target = level.findNearestMapStructure(StructureTags.ON_TREASURE_MAPS, site.altar(), MAP_SEARCH_CHUNKS,
                true /* skipKnownStructures */);
        if (target == null) {
            return Optional.empty();
        }
        var map = MapItem.create(level, target.getX(), target.getZ(), (byte) 1, true /* trackingPosition */,
                true /* unlimitedTracking */);
        MapItem.renderBiomePreviewMap(level, map);
        MapItemSavedData.addTargetDecoration(map, target, "+", MapDecorationTypes.RED_X);
        map.set(DataComponents.ITEM_NAME, Component.translatable("filled_map.buried_treasure"));
        return Optional.of(map);
    }

    /** 旧兵器带磨损：用掉两到六成。 */
    private static ItemStack worn(ItemStack stack, RandomSource random) {
        stack.setDamageValue(stack.getMaxDamage() * (2 + random.nextInt(5)) / 10);
        return stack;
    }

    private static ItemStack weapon(ServerLevel level, RandomSource random) {
        var stack = worn(new ItemStack(pick(WEAPONS, random)), random);
        if (random.nextInt(100) < ENCHANT_CHANCE) {
            stack = EnchantmentHelper.enchantItem(random, stack, ENCHANT_LEVEL, level.registryAccess(),
                    Optional.empty());
        }
        return stack;
    }

    private static ItemStack stew(RandomSource random) {
        List<Holder<MobEffect>> effects = List.of(MobEffects.NAUSEA, MobEffects.NIGHT_VISION, MobEffects.POISON,
                MobEffects.REGENERATION, MobEffects.BLINDNESS, MobEffects.SATURATION, MobEffects.WEAKNESS);
        var stack = new ItemStack(Items.SUSPICIOUS_STEW);
        int duration = STEW_SECONDS * TICKS / (1 + random.nextInt(4));
        var entry = new SuspiciousStewEffects.Entry(pick(effects, random), duration);
        stack.set(DataComponents.SUSPICIOUS_STEW_EFFECTS, new SuspiciousStewEffects(List.of(entry)));
        return stack;
    }

    /** 身上有没有脏货：带来路不正记号的；老档里成交时没抹标记的，认本夜的签。 */
    static boolean haunting(List<ItemStack> carried, String ticket) {
        return carried.stream().anyMatch(stack -> tainted(stack)
                || ticket.equals(ticketOf(stack)) && ware(stack).filter(Ware::dirtyGoods).isPresent());
    }

    static UUID lotId(String visitKey, Stall stall, int lot) {
        return TempleMarkets.id(visitKey + "/buy/" + stall.name() + "/" + lot);
    }
}
