package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.core.BodySnapshot;
import dev.kizuna.meridian.core.MeridianOpening;
import dev.kizuna.meridian.core.Realm;
import dev.kizuna.meridian.humanoid.server.HumanoidTier;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;

/**
 * 赏金客随身的几样：主手宽头钢刀（从生成起就提着），左手的悬赏榜文和铜钱串只在手势里出现。
 * 刀法走来犯头目配卷的同一个入口（功法库的 learn），用哪一式仍由类人的选式定。
 */
final class FameArms {
    static final String SABER_VOLUME = "meridian_story:saber_upper";
    private static final Identifier CASH = Identifier.parse("meridian_currency:cash_string");
    private static final Identifier CASH_IN_HAND = Identifier.fromNamespaceAndPath("meridian_story",
            "bounty_cash_in_hand");

    private FameArms() { }

    static void arm(Mob hunter) {
        hunter.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(TownSabers.STEEL_SABER));
    }

    /** 学会重脊刀法上卷，从自己这一档的起始级练起（和类人出生学卷同一把尺：游炁二级、真炁三级）。 */
    static void study(Mob hunter) {
        var service = TechniqueFabric.service();
        var id = hunter.getUUID();
        var forms = service.learn(id, SABER_VOLUME).stream().map(entry -> entry.technique().getId()).toList();
        var tier = tier(service.observe(id).orElseThrow().body());
        service.raisePractice(id, forms, switch (tier) {
            case MORTAL -> 1;
            case WANDERING_QI -> 2;
            case TRUE_QI -> 3;
        });
    }

    /** 功法库给的是领域快照，{@link HumanoidTier#of} 只收协议快照；判法和那边一样。 */
    private static HumanoidTier tier(BodySnapshot body) {
        if (body.realm() == Realm.TRUE_QI) {
            return HumanoidTier.TRUE_QI;
        }
        var opened = body.meridianStates().stream()
                .anyMatch(meridian -> meridian.opening().stage() == MeridianOpening.Stage.OPENED);
        return opened ? HumanoidTier.WANDERING_QI : HumanoidTier.MORTAL;
    }

    static void showPoster(Mob hunter) {
        hold(hunter, new ItemStack(TownBoard.POSTER));
    }

    static void showCash(Mob hunter) {
        hold(hunter, cash());
    }

    /** 手里那串铜钱。 */
    static ItemStack cash() {
        var cash = new ItemStack(BuiltInRegistries.ITEM.getValue(CASH));
        // 掂钱时手在下巴前下方：换个小一号的手持摆法，免得挡脸。
        cash.set(DataComponents.ITEM_MODEL, CASH_IN_HAND);
        return cash;
    }

    private static void hold(Mob hunter, ItemStack prop) {
        hunter.setItemSlot(EquipmentSlot.OFFHAND, prop);
        hunter.setDropChance(EquipmentSlot.OFFHAND, 0F);
    }

    /** 把左手的道具收掉；拿着别的东西不动。 */
    static void stow(Mob hunter) {
        var held = hunter.getOffhandItem();
        if (held.is(TownBoard.POSTER) || BuiltInRegistries.ITEM.getKey(held.getItem()).equals(CASH)) {
            hunter.setItemSlot(EquipmentSlot.OFFHAND, ItemStack.EMPTY);
        }
    }
}
