package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.protocol.pb.TechniqueMessages.TechniqueBook;
import java.util.List;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.item.ItemStack;

/**
 * 学会了功法、身上却没有它要的兵器：「江湖」窗写一行去哪弄（开局抽到枪法手里没有枪，孤星走查 L3）。
 * 只管 {@link #KINDS} 里这几类，都是写得出去处的；别的书（猪灵软剑一类）不提。
 */
final class LackedArms {
    /** 功法书「要拿什么」用的物品标签；去处写在语言键 {@code story.meridian_story.bearings.arms.<标签路径>}。 */
    static final List<String> KINDS = List.of("minecraft:spears", "meridian:sabers", "meridian:staves",
            "minecraft:swords", "meridian:hammers");

    private LackedArms() { }

    /** 缺的兵器，按 {@link #KINDS} 的次序；一本书认好几类时，有其中一类就不算缺。 */
    static List<String> of(ServerPlayer player) {
        var service = TechniqueFabric.service();
        if (service.observe(player.getUUID()).isEmpty()) {
            // 身体这一刻读不到（刚进服、倒下时）：先不说，下一秒再看。
            return List.of();
        }
        var wanted = service.known(player.getUUID()).stream()
                .flatMap(entry -> service.registry().bookOf(entry.technique()).stream()).distinct()
                .map(TechniqueBook::getHeldItemRules).map(rules -> List.copyOf(rules.getRequiredItemTagsList()))
                .filter(tags -> !tags.isEmpty()).distinct()
                .filter(tags -> tags.stream().noneMatch(tag -> carries(player, tag))).toList();
        return KINDS.stream().filter(kind -> wanted.stream().anyMatch(tags -> tags.contains(kind))).toList();
    }

    private static boolean carries(ServerPlayer player, String tag) {
        var kind = TagKey.create(Registries.ITEM, Identifier.parse(tag));
        return player.getInventory().contains((ItemStack stack) -> stack.is(kind))
                || GraveScabbard.scabbard(player).filter(slot -> slot.stack().is(kind)).isPresent();
    }
}
