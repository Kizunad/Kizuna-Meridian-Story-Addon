package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.inventory.MobInventories;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.fabric.TechniqueScrollItem;
import dev.kizuna.meridian.technique.fabric.TechniqueScrollItems;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueReference;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueVolume;
import dev.kizuna.meridian.technique.server.TechniqueService;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * 剧情人物给的功法卷：每类来源一个物品标签 {@code meridian_story:scrolls/<来源>}，量产流水线的式卡写
 * {@code { kind = "tag", tag = "meridian_story:scrolls/<来源>" }} 就把卷轴并进来，加书不改这里。
 * 后来给老来源添的卷写进 {@code <来源>_extra}：另抽一回，原来那池每卷的几率不变。
 *
 * <p>同一场按场次身份和来源名定种子挑卷，重试挑到的是同一卷。标签还空着（那部书还没出）时什么都不给，也不报错。
 * 给的那一下由各事件先把「已给」落进存档，再调这里放进背包，读档重进不会再给。</p>
 */
final class StoryScrolls {
    static final String ESCORT_PATRON = "escort_patron";
    static final String ESCORT_GUARD = "escort_guard";
    static final String ESCORT_CHIEF = "escort_chief";
    static final String RING_PRIZE = "ring_prize";
    static final String BEQUEST = "bequest";
    static final String FRANTIC_DISCIPLE = "frantic_disciple";
    static final String GUAN_BOSHENG = "guan_bosheng";
    static final String JIANG_ZHAOYAN = "jiang_zhaoyan";
    static final String YE_TINGJIANG = "ye_tingjiang";
    static final String FEI_TINGCHAO = "fei_tingchao";
    static final String TEMPLE_MASTER = "temple_master";
    /** 添头池的后缀：{@code scrolls/<来源>_extra}。 */
    private static final String EXTRA = "_extra";
    /** 添头几场里出一回；没列的来源没有添头。 */
    private static final Map<String, Integer> EXTRA_ONE_IN = Map.of(RING_PRIZE, 1, ESCORT_PATRON, 3,
            FRANTIC_DISCIPLE, 3, BEQUEST, 3, ESCORT_GUARD, 4, ESCORT_CHIEF, 4);
    private static final String NAMESPACE = "meridian_story";
    private static final long SALT = 0x5DEECE66DL;
    private static final Logger LOGGER = LoggerFactory.getLogger("meridian_story/scrolls");

    private StoryScrolls() { }

    static TagKey<Item> pool(String source) {
        return TagKey.create(Registries.ITEM, Identifier.fromNamespaceAndPath(NAMESPACE, "scrolls/" + source));
    }

    /** 一场一个种子：场次身份（案号、来客 UUID 之类）加来源名。 */
    static long seed(String scene, String source) {
        var bytes = (scene + "/" + source).getBytes(StandardCharsets.UTF_8);
        return UUID.nameUUIDFromBytes(bytes).getMostSignificantBits() ^ SALT;
    }

    static Optional<Item> pick(TagKey<Item> pool, long seed) {
        return pick(pool, seed, item -> false);
    }

    /** 池里有合 prefer 的卷就只在这些里挑，没有就在整池里挑；池按物品 ID 排序，换了模组加载顺序也挑到同一卷。 */
    static Optional<Item> pick(TagKey<Item> pool, long seed, Predicate<Item> prefer) {
        var all = new ArrayList<Item>();
        BuiltInRegistries.ITEM.getTagOrEmpty(pool).forEach(holder -> all.add(holder.value()));
        if (all.isEmpty()) {
            return Optional.empty();
        }
        all.sort(Comparator.comparing(item -> BuiltInRegistries.ITEM.getKey(item).toString()));
        var preferred = all.stream().filter(prefer).toList();
        var from = preferred.isEmpty() ? all : preferred;
        return Optional.of(from.get(RandomSource.create(seed).nextInt(from.size())));
    }

    static TagKey<Item> extraPool(String source) {
        return pool(source + EXTRA);
    }

    static Optional<Item> extra(String source, String scene) {
        return extra(source, scene, item -> false);
    }

    /**
     * 原来那一卷之外的添头：另一个池、另抽一回，不占原来那池的份额。按场次定种子，同一场抽出来的总是同一个结果；
     * 添头池里有合 prefer 的卷就必出那一卷。
     */
    static Optional<Item> extra(String source, String scene, Predicate<Item> prefer) {
        var drawn = pick(extraPool(source), seed(scene, source + EXTRA), prefer);
        long chance = seed(scene, source + EXTRA + "/chance");
        return drawn.filter(item -> prefer.test(item)
                || RandomSource.create(chance).nextInt(EXTRA_ONE_IN.get(source)) == 0);
    }

    static boolean holds(ItemStack stack, TagKey<Item> pool) {
        return !stack.isEmpty() && stack.is(pool);
    }

    /** 放进背包；背包满了落在脚下。 */
    static void give(ServerPlayer player, ItemStack stack) {
        if (!player.getInventory().add(stack)) {
            player.drop(stack, false /* throwRandomly */);
        }
    }

    /** PA-Mobs 的一次性手势标签前缀：读到就播 {@code gesture_<名>}（村民、流浪商人播 {@code _robed} 版），播完移除。 */
    static final String GESTURE = "kizuna_players_animation_mobs.gesture.";

    /**
     * 给的人先转过来对着你，摆着的姿态收住，做他自己那一下给卷的手势（{@code gesture}，各人各一段剪辑），
     * 再把卷交到你手上。剪辑还没进 PA 索引时 PA-Mobs 跳过手势，只转身收姿。
     */
    static void hand(Mob giver, ServerPlayer player, ItemStack stack, String gesture) {
        StoryPoses.face(giver, player.position());
        StoryPoses.talk(giver);
        giver.addTag(GESTURE + gesture);
        give(player, stack);
    }

    /** 塞进随身背囊：死了随身掉，剧情里也能从包里取出来。塞不下返回 false。 */
    static boolean arm(Mob mob, ItemStack stack) {
        var bag = MobInventories.open(mob);
        if (!bag.previewInsertion(stack).remainder().isEmpty()) {
            return false;
        }
        bag.insert(stack);
        return true;
    }

    /** 包里第一卷这个池里的卷，取出来；没有返回空。 */
    static ItemStack takeFrom(Mob mob, TagKey<Item> pool) {
        var bag = MobInventories.open(mob);
        for (int slot = 0; slot < dev.kizuna.meridian.inventory.MobInventory.SIZE; slot++) {
            if (holds(bag.peek(slot), pool)) {
                return bag.extract(slot, 1);
            }
        }
        return ItemStack.EMPTY;
    }

    static Optional<TechniqueVolume> volume(Item item) {
        return item instanceof TechniqueScrollItem scroll ? Optional.of(scroll.scroll().volume()) : Optional.empty();
    }

    /**
     * 让他身上确实会这一卷（前置卷先学）：「死后掉落」的 KnowsVolume 条件、他打你时用的式都对得上。
     * 境界不够、目录里没有都只记一笔，不拦剧情。
     */
    static boolean teach(Mob mob, Item scroll) {
        var volume = volume(scroll);
        if (volume.isEmpty() || !TechniqueFabric.running()) {
            return false;
        }
        var service = TechniqueFabric.service();
        var registry = service.registry();
        var ordered = new LinkedHashSet<String>();
        collect(volume.get().getId(), id -> registry.findVolume(id)
                .<List<String>>map(TechniqueVolume::getPrerequisiteVolumeIdsList).orElse(List.of()), ordered);
        try {
            ordered.forEach(id -> service.learn(mob.getUUID(), id));
            return true;
        } catch (IllegalArgumentException | IllegalStateException | TechniqueService.NoHostException refused) {
            // 宿主还没认领他（刚生成、实体分段没接上）也只记一笔：剧情照走，不让异常冒到服务器 tick 外。
            LOGGER.warn("剧情人物 {} 学不了 {}：{}", mob.getUUID(), volume.get().getId(), refused.getMessage());
            return false;
        }
    }

    /**
     * 功法宿主眼下认不认得这个剧情人物。刚请来的人在实体分段接上之前原版查不到，宿主也认不出，
     * 这时学式会抛 {@link TechniqueService.NoHostException}；先问这一句，认不出就下一刻再来。
     */
    static boolean hosted(Mob mob) {
        return TechniqueFabric.running() && TechniqueFabric.service().statusHost(mob.getUUID()).isPresent();
    }

    private static void collect(String id, java.util.function.Function<String, List<String>> prerequisites,
                                Set<String> into) {
        if (into.contains(id)) {
            return;
        }
        prerequisites.apply(id).forEach(before -> collect(before, prerequisites, into));
        into.add(id);
    }

    /** 这卷所在的那部书，本人已经整卷会了另一卷（多半是上卷）。 */
    static Predicate<Item> started(ServerPlayer player) {
        if (!TechniqueFabric.running()) {
            return item -> false;
        }
        Set<TechniqueReference> known = TechniqueFabric.service().known(player.getUUID()).stream()
                .map(TechniqueService.KnownEntry::technique).collect(Collectors.toSet());
        var volumes = TechniqueScrollItems.scrolls().values().stream().map(item -> item.scroll().volume()).toList();
        return item -> volume(item).filter(own -> volumes.stream().anyMatch(other ->
                other.getBookId().equals(own.getBookId()) && !other.getId().equals(own.getId())
                        && !other.getTechniquesList().isEmpty()
                        && known.containsAll(other.getTechniquesList()))).isPresent();
    }
}
