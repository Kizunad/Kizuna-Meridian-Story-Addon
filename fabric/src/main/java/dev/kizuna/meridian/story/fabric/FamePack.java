package dev.kizuna.meridian.story.fabric;

import com.mojang.math.Transformation;
import dev.kizuna.meridian.story.fabric.mixin.FameDisplayInvoker;
import dev.kizuna.meridian.story.fabric.mixin.FameItemDisplayInvoker;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.creativetab.v1.CreativeModeTabEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Display;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * 慕名行商的货担：挑着时在主手，放下时换成脚边的一个物品展示实体，拿起时反过来。
 *
 * <p>规矩（orch 12-08）：只进调试创造栏（管理员物品栏）；行商死亡、被缴械都不掉，玩家拿不到；
 * 展示实体随行商退场一起清。掉成物品实体的一律当场清掉，读档后没有主人的展示实体也清掉。
 */
final class FamePack {
    static final String DISPLAY_TAG = "meridian_story.fame_pack";
    private static final String OWNER_TAG = "meridian_story.fame_pack_owner:";
    /**
     * 地上那副货担在他自身坐标里的位置、转角（格）。要的是绕 Y 180°（竹箱在前，和挑着时一致），原版画物品展示实体时
     * 自己会再绕 Y 转 180°，所以这里不转；再写一次 180° 就前后颠倒（12-11 录像查出）。
     */
    static final Vector3f GROUND_OFFSET = new Vector3f(-0.5625F, -0.1247F, -0.3123F);
    static final Quaternionf GROUND_TURN = new Quaternionf();
    private static final Vector3f GROUND_SCALE = new Vector3f(1F, 1F, 1F);
    static final Item PACK = register("fame_admirer_load");
    /** 行商 → 他脚边那只货担的展示实体。 */
    private static final Map<UUID, UUID> DOWN = new HashMap<>();
    /** 正挑着货担的行商。 */
    private static final Set<UUID> CARRYING = new HashSet<>();
    private static final List<Entity> STRAY = new ArrayList<>();

    private FamePack() { }

    static void initialize() {
        var tab = ResourceKey.create(Registries.CREATIVE_MODE_TAB, Identifier.parse("minecraft:op_blocks"));
        CreativeModeTabEvents.modifyOutputEvent(tab).register(output -> output.accept(PACK));
        // 加载回调里不直接删实体，记下来在本刻末尾清。
        ServerEntityEvents.ENTITY_LOAD.register((entity, level) -> {
            if (entity instanceof ItemEntity item && item.getItem().is(PACK)) {
                // 不论怎么掉出来的（死亡、缴械、别的模组把手里东西打落），都不留给玩家捡。
                STRAY.add(item);
            } else if (entity instanceof Display.ItemDisplay display && display.entityTags().contains(DISPLAY_TAG)
                    && !DOWN.containsValue(display.getUUID())) {
                // 读档或区块回来时没人认领的货担：行商早已不在。
                STRAY.add(display);
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            STRAY.forEach(Entity::discard);
            STRAY.clear();
            sweep(server);
            shoulder(server);
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            DOWN.clear();
            CARRYING.clear();
            STRAY.clear();
        });
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> CARRYING.remove(entity.getUUID()));
    }

    /** 行商到场前：货担挑在主手，死了也不掉。 */
    static void carry(Mob peddler) {
        CARRYING.add(peddler.getUUID());
        shoulder(peddler);
    }

    /**
     * 原版村民离玩家四格以内会「亮货」（ShowTradesToPlayer），没货可亮就把主手清空：他一走近、一转身告辞，担子就没了。
     * 挑着期间每刻末补回去；装备同步在下一刻 AI 之前，客户端看不到中间那一下。
     */
    private static void shoulder(MinecraftServer server) {
        for (UUID id : CARRYING) {
            if (find(server, id) instanceof Mob peddler && peddler.isAlive() && !peddler.getMainHandItem().is(PACK)) {
                shoulder(peddler);
            }
        }
    }

    private static void shoulder(Mob peddler) {
        peddler.setItemSlot(EquipmentSlot.MAINHAND, new ItemStack(PACK));
        peddler.setDropChance(EquipmentSlot.MAINHAND, 0F);
    }

    /**
     * 卸担到第 38 tick（{@link FameActs#ARRIVE_RELEASE}）：手里收掉，脚边摆上同一模型。点位、转角是 opus-npc-idle 从剪辑反算的
     * （WIRING.md 第 3 节）：在他自身坐标里（+Z 正前、+X 左手边）放在右后方脚边、绕 Y 转 180°（由原版渲染转）；展示实体的朝向取他落担时的身体朝向，
     * 原版展示实体按 rotY(−yaw) 转，和生物身体同一个转法，所以变换直接写局部值。
     */
    static void putDown(Mob peddler, float body) {
        if (DOWN.containsKey(peddler.getUUID()) || !(peddler.level() instanceof ServerLevel level)) {
            return;
        }
        CARRYING.remove(peddler.getUUID());
        peddler.setItemSlot(EquipmentSlot.MAINHAND, ItemStack.EMPTY);
        var display = EntityTypes.ITEM_DISPLAY.create(level, EntitySpawnReason.TRIGGERED);
        if (display == null) {
            return;
        }
        display.snapTo(peddler.getX(), peddler.getY(), peddler.getZ(), body, 0F);
        display.getSlot(0).set(new ItemStack(PACK));
        ((FameItemDisplayInvoker) display).meridianStory$setItemTransform(ItemDisplayContext.NONE);
        ((FameDisplayInvoker) display).meridianStory$setTransformation(new Transformation(new Vector3f(GROUND_OFFSET),
                new Quaternionf(GROUND_TURN), new Vector3f(GROUND_SCALE), new Quaternionf()));
        display.addTag(DISPLAY_TAG);
        display.addTag(OWNER_TAG + peddler.getUUID());
        // 先登记再加进世界：加载回调会把没登记的当成没主的清掉。
        DOWN.put(peddler.getUUID(), display.getUUID());
        level.addFreshEntity(display);
    }

    /** 挑担作别到第 21 tick（{@link FameActs#FAREWELL_GRAB}）：脚边的收掉，重新挑回手里。 */
    static void pickUp(Mob peddler) {
        clear(peddler.level().getServer(), peddler.getUUID());
        if (peddler.isAlive()) {
            carry(peddler);
        }
    }

    static boolean isDown(Mob peddler) {
        return DOWN.containsKey(peddler.getUUID());
    }

    static Optional<UUID> displayOf(UUID peddler) {
        return Optional.ofNullable(DOWN.get(peddler));
    }

    private static void sweep(MinecraftServer server) {
        // 行商不在了（死了、退场消失了、被别的东西清了）：他脚边的货担跟着清。
        for (var entry : Map.copyOf(DOWN).entrySet()) {
            if (!(find(server, entry.getKey()) instanceof Mob peddler) || !peddler.isAlive()) {
                clear(server, entry.getKey());
            }
        }
    }

    private static void clear(MinecraftServer server, UUID peddler) {
        var display = DOWN.remove(peddler);
        if (display != null && find(server, display) instanceof Entity entity) {
            entity.discard();
        }
    }

    private static Entity find(MinecraftServer server, UUID id) {
        for (ServerLevel level : server.getAllLevels()) {
            var entity = level.getEntity(id);
            if (entity != null) {
                return entity;
            }
        }
        return null;
    }

    private static Item register(String name) {
        var id = Identifier.fromNamespaceAndPath("meridian_story", name);
        var key = ResourceKey.create(Registries.ITEM, id);
        return Registry.register(BuiltInRegistries.ITEM, key, new Item(new Item.Properties().setId(key).stacksTo(1)));
    }
}
