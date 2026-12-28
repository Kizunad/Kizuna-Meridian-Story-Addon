package dev.kizuna.meridian.story.fabric;

import dev.kizuna.backpack3d.api.AccessoryAppearance;
import dev.kizuna.backpack3d.api.WornAccessories;
import dev.kizuna.meridian.protocol.pb.ActivityMessages.BodyActivity;
import dev.kizuna.meridian.protocol.pb.BodyMessages.BodySnapshot;
import dev.kizuna.meridian.protocol.pb.BodyMessages.CapabilityModifier;
import dev.kizuna.meridian.protocol.pb.BodyMessages.CurvePoint;
import dev.kizuna.meridian.protocol.pb.BodyMessages.TissueDefinition;
import dev.kizuna.meridian.protocol.pb.HealthMessages.FatigueRelief;
import dev.kizuna.meridian.sounds.MeridianSounds;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.GraveKeeper;
import dev.kizuna.meridian.story.server.GraveScabbardRules;
import dev.kizuna.meridian.story.server.StoryProgress;
import dev.kizuna.playeranimation.server.ServerPlayerAnimations;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * 剑鞘（BS3D 挂件 {@code meridian_story:grave_scabbard}）斜背在背后，什么剑都收（标签 {@code meridian_story:scabbard_blades}）。
 * 下面这套效果只认剑冢守墓人本人的旧剑，别的剑、别人的旧剑在鞘里都不触发：
 * 战斗中原版生命降到三成以下自动触发一次，十五秒里运动肌爆发提高、疲劳恢复加快，触发那一刻回三成耐力。
 * 两次至少隔一个在线日；每次触发扣剑最大耐久的五分之一。耐久扣到底时停在一点、记「将断」，
 * 效果结束后的下一次挥击或受击时剑在交手中崩断，鞘里换成「断裂的旧剑」（同一剑号）。拔出来拿在手里（挂件栏主手）时不触发。
 * 拔出来砍人照原版掉耐久，砍到断同样变成断剑（{@link #snap}，由 ItemStack 的 mixin 调用）。
 * 界面不出次数：玩家看到的只是剑越用越旧，剩不到两成时鞘里的剑柄显出裂口，周前辈来访多一句提醒。
 */
public final class GraveScabbard {
    static final Identifier TYPE = Identifier.parse("meridian_story:grave_scabbard");
    static final String SOURCE = StoryProgress.KEY;
    private static final String MODIFIER_PREFIX = StoryProgress.KEY + "/scabbard/";
    private static final String DON_CLIP = "grave_scabbard_don";
    private static final String DOFF_CLIP = "grave_scabbard_doff";
    private static final String MUSCLE_KIND = "human:muscle";
    private static final String BREATHING_TAG = "human:breathing";
    private static final String DIAPHRAGM = "diaphragm";
    private static final int MAX_MODIFIERS = 32;
    private static final int WATCH_INTERVAL = 5;
    private static final List<String> SHEATH = List.of("sheath");
    /** 模型里按剑画的剑柄组；不在表里的剑画 hilt_plain。 */
    private static final Map<Item, String> HILTS = Map.of(
            Items.WOODEN_SWORD, "hilt_wood", Items.STONE_SWORD, "hilt_stone", Items.COPPER_SWORD, "hilt_copper",
            Items.IRON_SWORD, "hilt_iron", Items.GOLDEN_SWORD, "hilt_gold", Items.DIAMOND_SWORD, "hilt_diamond",
            Items.NETHERITE_SWORD, "hilt_netherite");
    private static StoryStore store;
    private static StoryBodies bodies;
    /** 最近一次交手（挨生物打或打生物）的世界 tick。 */
    private static final Map<UUID, Long> exchanges = new HashMap<>();
    /** 这一阵效果到哪个世界 tick 为止。 */
    private static final Map<UUID, Long> surging = new HashMap<>();
    /** 上次看到身上挂着的剑鞘实例；变化时播系鞘、解鞘动作。 */
    private static final Map<UUID, String> worn = new HashMap<>();
    /** 只给 GameTest 用：玩家的血条是身体 HP 的投影（Vanilla-Healing 拦了 setHealth），测试按人指定「现在几成血」。 */
    private static final Map<UUID, Float> testHealthRatio = new HashMap<>();

    private GraveScabbard() {
        // 只有静态登记与事件处理。
    }

    static void register(StoryStore storyStore, StoryBodies storyBodies) {
        store = storyStore;
        bodies = storyBodies;
        AccessoryAppearance.register(TYPE, GraveScabbard::segments);
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, base, taken, blocked) -> {
            // 挨了生物的打：记一次交手；打人的若是玩家，也记它一次。
            if (!(source.getEntity() instanceof LivingEntity attacker)) {
                return;
            }
            if (entity instanceof ServerPlayer player) {
                exchanged(player);
            }
            if (attacker instanceof ServerPlayer player && entity != player) {
                exchanged(player);
            }
        });
        AttackEntityCallback.EVENT.register((player, level, hand, target, hit) -> {
            // 挥击落在生物身上（不管打没打疼）也算交手。
            if (player instanceof ServerPlayer server && target instanceof LivingEntity) {
                exchanged(server);
            }
            return InteractionResult.PASS;
        });
    }

    static void leave(ServerPlayer player) {
        exchanges.remove(player.getUUID());
        surging.remove(player.getUUID());
        worn.remove(player.getUUID());
        testHealthRatio.remove(player.getUUID());
    }

    static void testHealthRatio(ServerPlayer player, float ratio) {
        testHealthRatio.put(player.getUUID(), ratio);
    }

    /** 每 tick 每名玩家：系鞘、解鞘播动作。 */
    static void watch(ServerPlayer player) {
        if (player.level().getGameTime() % WATCH_INTERVAL != 0) {
            return;
        }
        String now = scabbard(player).map(WornAccessories.Slot::accessoryId).orElse("");
        String before = worn.getOrDefault(player.getUUID(), now);
        worn.put(player.getUUID(), now);
        if (now.equals(before)) {
            return;
        }
        if (before.isEmpty()) {
            ServerPlayerAnimations.play(player, DON_CLIP);
        } else if (now.isEmpty()) {
            ServerPlayerAnimations.play(player, DOFF_CLIP);
        }
    }

    private static void exchanged(ServerPlayer player) {
        // 先看「将断」的剑是不是在这一下交手里断，再看要不要触发。
        long tick = player.level().getGameTime();
        exchanges.put(player.getUUID(), tick);
        var view = store.read(player);
        if (view.isEmpty() || !GraveVisits.ORIGIN.equals(view.get().facts().origin())) {
            return;
        }
        var grave = view.get().progress().getGrave();
        if (grave.getSwordBreaking() && tick >= surging.getOrDefault(player.getUUID(), 0L)) {
            breakSheathed(player, grave);
            return;
        }
        trigger(player, view.get());
    }

    private static void trigger(ServerPlayer player, StoryStore.View view) {
        // 条件：本人旧剑在鞘里（没拔出来）、战斗中、残血、冷却过了、上一阵已经结束。
        var rules = GraveScabbardRules.configured();
        var grave = view.progress().getGrave();
        long tick = player.level().getGameTime();
        var slot = scabbard(player).filter(s -> !s.held()
                && GraveItems.bound(s.stack(), GraveItems.SWORD, grave.getSwordSerial()));
        long last = grave.hasScabbardTriggered() ? grave.getScabbardTriggered() : -1;
        if (slot.isEmpty() || !low(player, rules)
                || !rules.inCombat(exchanges.getOrDefault(player.getUUID(), -1L), tick)
                || !rules.cooled(last, view.facts().ticks()) || tick < surging.getOrDefault(player.getUUID(), 0L)
                || grave.getSwordBreaking()) {
            return;
        }
        var sword = slot.get().stack();
        int damage = rules.damageAfterTrigger(sword.getDamageValue(), sword.getMaxDamage());
        boolean breaking = damage >= sword.getMaxDamage() - 1;
        var spent = sword.copy();
        spent.setDamageValue(damage);
        long online = view.facts().ticks();
        if (!store.change(player, current -> {
            var keeper = current.progress().getGrave();
            if (!keeper.equals(grave)) {
                return current.progress();
            }
            var next = keeper.toBuilder().setScabbardTriggered(online).setSwordBreaking(breaking).build();
            return current.progress().toBuilder().setGrave(next).build();
        })) {
            return;
        }
        if (!WornAccessories.replace(player, slot.get().accessoryId(), slot.get().index(), sword, spent)) {
            return;
        }
        surging.put(player.getUUID(), tick + rules.durationTicks());
        strengthen(player, rules);
        player.addEffect(new MobEffectInstance(GraveResolve.EFFECT, rules.durationTicks()));
        StoryChat.narrate(player, "story.meridian_story.scabbard.surge");
        var at = player.position();
        player.level().playSound(null, at.x, at.y + 1, at.z,
                MeridianSounds.get("weapon.scabbard.surge"), SoundSource.PLAYERS, 0.6f,
                1);
    }

    private static boolean low(ServerPlayer player, GraveScabbardRules rules) {
        Float ratio = testHealthRatio.get(player.getUUID());
        if (ratio != null) {
            return rules.lowHealth(ratio, 1);
        }
        return rules.lowHealth(player.getHealth(), player.getMaxHealth());
    }

    private static void strengthen(ServerPlayer player, GraveScabbardRules rules) {
        // 运动肌逐块挂爆发和恢复倍率（身体修正每具最多 32 条，满了就少挂几块），再按各肌疲劳上限卸三成疲劳。
        var body = bodies.read(player);
        if (body.isEmpty()) {
            return;
        }
        var muscles = muscles(body.get());
        long now = body.get().getSettledAt().getElapsedMillis();
        int free = Math.max(0, MAX_MODIFIERS - body.get().getModifiersCount());
        String batch = MODIFIER_PREFIX + UUID.randomUUID() + "/";
        var plan = BodyActivity.newBuilder();
        for (var muscle : muscles.subList(0, Math.min(free, muscles.size()))) {
            plan.addAddModifiers(modifier(batch + muscle.getId(), muscle.getId(), now, rules));
        }
        if (plan.getAddModifiersCount() > 0) {
            bodies.apply(player, body.get(), StoryProgress.KEY, plan.build());
        }
        var refreshed = bodies.read(player);
        if (refreshed.isEmpty()) {
            return;
        }
        var fatigue = new HashMap<String, Double>();
        refreshed.get().getTissueStatesList().forEach(state -> fatigue.put(state.getId(), state.getFatigue()));
        var doses = new ArrayList<FatigueRelief>();
        for (var muscle : muscles(refreshed.get())) {
            double relief = rules.fatigueRelief(fatigue.getOrDefault(muscle.getId(), 0.0),
                    muscle.getFatigueCapacity());
            if (relief > 0) {
                doses.add(FatigueRelief.newBuilder().setTissueId(muscle.getId()).setAmount(relief).build());
            }
        }
        bodies.restore(player, refreshed.get(), SOURCE, doses);
    }

    private static List<TissueDefinition> muscles(BodySnapshot body) {
        // 和 Human 的耐力读数同一个范围：肌肉、去掉膈肌和呼吸用途的组织。
        return body.getStructure().getTissuesList().stream()
                .filter(tissue -> tissue.getKind().equals(MUSCLE_KIND) && !tissue.getId().equals(DIAPHRAGM)
                        && !tissue.getTagsList().contains(BREATHING_TAG))
                .toList();
    }

    private static CapabilityModifier modifier(String id, String tissue, long now, GraveScabbardRules rules) {
        // 起止阶跃，持续期间爆发与恢复按倍率乘在当前能力上（已含成长、疲劳、伤势）。
        return CapabilityModifier.newBuilder()
                .setId(id)
                .setSource(SOURCE)
                .setTissueId(tissue)
                .setStartMillis(now)
                .setStrengthPeak(1)
                .setBurstPeak(rules.burstPeak())
                .setEndurancePeak(1)
                .setRecoveryPeak(rules.recoveryPeak())
                .addCurve(CurvePoint.newBuilder().setValue(1))
                .addCurve(CurvePoint.newBuilder().setOffsetMillis(rules.durationMillis()).setValue(1))
                .build();
    }

    private static void breakSheathed(ServerPlayer player, GraveKeeper grave) {
        // 「将断」的剑在这一下交手里崩断：鞘里换成同号的断剑；剑不在鞘里时等它下次被拔出来用坏（snap）。
        var slot = scabbard(player).filter(s -> GraveItems.bound(s.stack(), GraveItems.SWORD, grave.getSwordSerial()));
        if (slot.isEmpty()) {
            return;
        }
        var sword = slot.get().stack();
        if (!WornAccessories.replace(player, slot.get().accessoryId(), slot.get().index(), sword, broken(sword))) {
            return;
        }
        settled(player, grave);
        snapped(player);
    }

    /**
     * 拔出来用的旧剑在原版损耗里用到断（ItemStack.hurtAndBreak 的 mixin 调用）：不让它消失，原处换成同号的断剑。
     * 返回 true 表示已经接手，原版这次损耗不再做。
     */
    public static boolean snap(ItemStack stack, LivingEntity owner, EquipmentSlot slot, int amount) {
        if (!stack.is(GraveItems.SWORD) || !(owner instanceof ServerPlayer player)
                || stack.getDamageValue() + amount < stack.getMaxDamage()) {
            return false;
        }
        player.setItemSlot(slot, broken(stack));
        store.read(player).ifPresent(view -> settled(player, view.progress().getGrave()));
        snapped(player);
        return true;
    }

    private static void settled(ServerPlayer player, GraveKeeper before) {
        // 剑断了，「将断」清掉；重铸出来的新剑从头算。
        if (!before.getSwordBreaking()) {
            return;
        }
        store.change(player, current -> {
            var keeper = current.progress().getGrave().toBuilder().setSwordBreaking(false).build();
            return current.progress().toBuilder().setGrave(keeper).build();
        });
    }

    private static void snapped(ServerPlayer player) {
        // 旁白写交手里的事，不提效果和次数。
        StoryChat.narrate(player, "story.meridian_story.scabbard.snapped");
        var level = (ServerLevel) player.level();
        var at = player.position();
        level.playSound(null, at.x, at.y + 1, at.z,
                MeridianSounds.get("weapon.scabbard.snap"), SoundSource.PLAYERS, 0.9f, 1);
        level.sendParticles(ParticleTypes.CRIT, at.x, at.y + 1, at.z, 8, 0.2, 0.2, 0.2, 0.1);
    }

    private static ItemStack broken(ItemStack sword) {
        // 断剑只带剑号，磨过几次、耐久都不带过去：重铸出来的剑从新算。
        var piece = new ItemStack(GraveItems.BROKEN_SWORD);
        var data = sword.get(DataComponents.CUSTOM_DATA);
        if (data != null) {
            var tag = data.copyTag();
            var kept = new net.minecraft.nbt.CompoundTag();
            kept.putString("inheritance", tag.getStringOr("inheritance", ""));
            piece.set(DataComponents.CUSTOM_DATA, net.minecraft.world.item.component.CustomData.of(kept));
        }
        return piece;
    }

    /** 身上挂着的剑鞘那一格；没挂时为空。 */
    static Optional<WornAccessories.Slot> scabbard(ServerPlayer player) {
        return WornAccessories.slots(player).stream().filter(slot -> slot.type().equals(TYPE)).findFirst();
    }

    /** 养父的旧剑（没断的）在鞘里、手上或物品栏里。 */
    static boolean carriesSword(ServerPlayer player) {
        return scabbard(player).filter(slot -> slot.stack().is(GraveItems.SWORD)).isPresent()
                || player.getInventory().contains(stack -> stack.is(GraveItems.SWORD));
    }

    /** 玩家本人的旧剑：鞘里、手上或物品栏里第一把；剩不到两成时周前辈提醒。 */
    static boolean cracked(ServerPlayer player, String serial) {
        var rules = GraveScabbardRules.configured();
        var sheathed = scabbard(player).map(WornAccessories.Slot::stack).stream();
        var carried = player.getInventory().getNonEquipmentItems().stream();
        return java.util.stream.Stream.concat(sheathed, carried)
                .filter(stack -> GraveItems.bound(stack, GraveItems.SWORD, serial))
                .findFirst()
                .map(stack -> rules.cracked(stack.getDamageValue(), stack.getMaxDamage()))
                .orElse(false);
    }

    private static List<String> segments(List<ItemStack> slots) {
        // 服务端算可见段：空鞘、旧剑、带裂口的旧剑柄、半截断剑、别的剑的剑柄。客户端不知道耐久。
        var stack = slots.isEmpty() ? ItemStack.EMPTY : slots.getFirst();
        if (stack.is(GraveItems.BROKEN_SWORD)) {
            return List.of("sheath", "broken");
        }
        if (stack.is(GraveItems.SWORD)) {
            var rules = GraveScabbardRules.configured();
            String hilt = rules.cracked(stack.getDamageValue(), stack.getMaxDamage()) ? "sword_cracked" : "sword";
            return List.of("sheath", hilt);
        }
        if (!stack.isEmpty()) {
            // 别的剑：原版七种材质各有剑柄，其余用通用剑柄，不画成旧剑。
            return List.of("sheath", HILTS.getOrDefault(stack.getItem(), "hilt_plain"));
        }
        return SHEATH;
    }
}
