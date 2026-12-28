package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.currency.CurrencyService;
import dev.kizuna.meridian.currency.TradeRejected;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadInn;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.RoadsideCase;
import dev.kizuna.meridian.story.server.RoadsideRules;
import dev.kizuna.meridian.technique.fabric.TechniqueFabric;
import dev.kizuna.meridian.technique.server.TechniqueService;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.arguments.EntityAnchorArgument;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.gossip.GossipType;
import net.minecraft.world.entity.npc.villager.Villager;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.TrapDoorBlock;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/**
 * 通用事件 1「黑店」：黄昏进前厅，掌柜递酒。喝、装醉、掀桌三路互斥，按已锁定的路线续场。
 * 失物和奖货都走 Currency 的案级托管匣；演员只认本案拥有者，别人的出手和取物都不替本人作答。
 */
final class BlackInn {
    static final String KIND = "road_inn";
    static final String KEY = MountainEncounters.PREFIX + KIND + ".";
    static final int DRINK = 0;
    static final int PRETEND = 1;
    static final int SLIP = 2;
    static final int HEARD = 3;
    static final int KNEW = 4;
    static final long REST = 6 * MountainEncounters.DAY;
    static final String DRINKING = "drinking";
    static final String ASLEEP = "asleep";
    static final String TRAIL = "trail";
    static final String SLUMPED = "slumped";
    static final String KNIFE = "knife";
    static final String SLIPPING = "slipping";
    static final String CELLAR = "cellar";
    static final String BRAWL = "brawl";
    static final String CAPTIVE = "captive";
    /** 说了实话：柴房的人松了绑蹲下缓脚，过一阵才开口。 */
    static final String ANSWERING = "answering";
    static final String KEEPER = "keeper";
    static final String TRAVELER = "traveler";
    static final String GUEST = "guest";
    static final String STAFF = "staff_";
    static final int DRINK_GOOD = 50;
    static final int FIGHT_GOOD = 60;
    static final int OVERTURN_GOOD = 50;
    static final int LATE = 18000;
    static final int SLEEP = 200;
    static final int SILENCE = 120;
    private static final int KNOCK = 3;
    private static final int KNOCK_AGAIN = 32;
    private static final String TAG = "meridian_story.road_inn_actor";
    private static final String OWNER = "meridian_story.road_inn_owner.";
    private static final long LOCK_MILLIS = 2000;
    private static final int WITNESS_RANGE = 12;
    private static final int GOSSIP = 10;
    private static final int THANKS_CAP = 9;
    private static final int FLEE = 24;
    private static final double ROUT = 0.4;
    private static final double LOSS = 0.3;
    private static final double DOOR_REACH = 1.6;
    private static final Identifier COPPER = Identifier.parse("meridian_currency:copper_cash");
    /** 开场要同时放下的三处人位：柜后的掌柜、柴房里被绑的旅人、邻座的客人。 */
    private static final List<BlockPos> POSTS = List.of(RoadInns.KEEPER, RoadInns.CAPTIVE, RoadInns.WITNESS);
    private final MountainEncounters events;
    /** 掌柜还在走进店的路上、还没递酒的玩家：人到了柜台再报选项。只在内存里，断线后搭话照样报。 */
    private final java.util.Set<UUID> awaiting = new java.util.HashSet<>();

    /** 拍过哪家关着的店的门：走远了再来才再拍一回。 */
    private final java.util.Map<UUID, BlockPos> knocked = new java.util.HashMap<>();

    BlackInn(MountainEncounters events) {
        this.events = events;
    }

    static MutableComponent text(String suffix, Object... args) {
        return Component.translatable(KEY + suffix, args);
    }

    void register() {
        BoundTraveler.register();
        InnTimeline.register();
        ServerEntityEvents.ENTITY_LOAD.register((actor, level) -> {
            if (actor instanceof Mob mob && mob.entityTags().contains(TAG)) {
                level.getServer().execute(() -> reconcile(mob));
            }
        });
        UseEntityCallback.EVENT.register((user, level, hand, target, hit) -> {
            if (!(target instanceof Mob mob) || !mob.entityTags().contains(TAG)) {
                return InteractionResult.PASS;
            }
            if (user instanceof ServerPlayer player && player.isShiftKeyDown() && MountainEncounters.near(player, mob)) {
                events.current(player).filter(c -> c.hasInn() && owns(c, mob)).ifPresent(c -> talk(player, c, mob));
            }
            return InteractionResult.SUCCESS;
        });
        AttackEntityCallback.EVENT.register((user, level, hand, target, hit) -> {
            if (user instanceof ServerPlayer player && target instanceof Mob mob && mob.entityTags().contains(TAG)
                    && MountainEncounters.near(player, mob)) {
                strike(player, mob);
            }
            return InteractionResult.PASS;
        });
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (entity instanceof Mob mob && mob.entityTags().contains(TAG)
                    && source.getEntity() instanceof ServerPlayer player
                    && source.getDirectEntity() instanceof Projectile arrow && arrow.getOwner() == player) {
                strike(player, mob);
            }
            return true;
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof Mob mob && mob.entityTags().contains(TAG)) {
                owner(mob).ifPresent(player -> events.current(player).filter(RoadsideCase::hasInn)
                        .ifPresent(c -> fell(player, c, mob)));
            }
        });
        UseBlockCallback.EVENT.register((user, level, hand, hit) -> {
            if (user instanceof ServerPlayer player && level instanceof ServerLevel server) {
                return claim(player, server, hit.getBlockPos());
            }
            return InteractionResult.PASS;
        });
    }

    // ---- 开场 ----

    boolean approach(ServerPlayer player, StoryStore.View view) {
        var level = player.level();
        long time = Math.floorMod(level.getOverworldClockTime(), MountainEncounters.DAY);
        var road = view.progress().getRoadside();
        var inns = RoadInns.get(level);
        var feet = player.blockPosition();
        var nearby = inns.nearby(feet);
        var look = nearby.map(site -> InnTimeline.look(level, site)).orElse(InnTimeline.Look.USUAL);
        if (look == InnTimeline.Look.SHUT || look == InnTimeline.Look.HONEST && !StoryInnsDesk.tended()) {
            knock(player, nearby.get());
            return false;
        }
        knocked.remove(player.getUUID());
        if (look == InnTimeline.Look.HONEST) {
            return false;
        }
        // 有人陷在里头的那几日不看歇期：路上听人说起，赶得回来。
        if (time < LastRequest.DUSK || time >= LastRequest.NIGHT || look != InnTimeline.Look.TAKEN
                && view.facts().ticks() < road.getRestByKindOrDefault(KIND, 0L)) {
            return false;
        }
        if (nearby.isEmpty()) {
            if (RoadsideRules.opens(FallenCultivator.seed(player), FallenCultivator.tile(feet))) {
                inns.search(level, feet, PropSites.heading(player));
            }
            return false;
        }
        var site = nearby.get();
        if (!site.caseId().isEmpty() || site.version() != RoadInns.VERSION || !site.inFrontRoom(feet)
                || !staffable(level, site)) {
            return false;
        }
        return open(player, view, site);
    }

    /** 关着的店：走到门口拍一回门，没人应。 */
    private void knock(ServerPlayer player, RoadInns.Site site) {
        var door = site.at(RoadInns.FRONT_DOOR);
        var feet = player.blockPosition();
        if (!door.closerThan(feet, KNOCK_AGAIN)) {
            knocked.remove(player.getUUID());
        } else if ((door.closerThan(feet, KNOCK) || site.inFrontRoom(feet))
                && !site.origin().equals(knocked.put(player.getUUID(), site.origin()))) {
            StoryChat.narrate(player, KEY + (InnTimeline.reportedShut(player, site) ? "shut.reported" : "shut.routed"));
        }
    }

    /**
     * 三处人位所在的区块都在跑实体才开场。柴房常落在隔壁区块：刚到、服务器吃紧时它可能还没载好，这一步就不开、
     * 一个人也不放，人还在前厅里，下一步再看。只看「已载入」不够：放进还不能访问的实体分区的人 getEntity 找不到，
     * 开场失败撤不回、收场时也领不走，玩家眼前也还空着就先开了口。
     */
    private static boolean staffable(ServerLevel level, RoadInns.Site site) {
        return POSTS.stream().allMatch(post -> level.isPositionEntityTicking(site.at(post)));
    }

    boolean open(ServerPlayer player, StoryStore.View view, RoadInns.Site site) {
        var road = view.progress().getRoadside();
        var risks = InnGoods.atRisk(player);
        var inn = RoadInn.newBuilder()
                .setInn(site.origin().asLong())
                .addAllAtRisk(InnGoods.signatures(risks))
                .setTaken(InnTimeline.look(player.level(), site) == InnTimeline.Look.TAKEN)
                .build();
        var scene = MountainEncounters.scene(player, road, KIND, site.origin()).setInn(inn);
        var level = player.level();
        scene.putCast(TRAVELER, UUID.randomUUID().toString());
        scene.putCast(GUEST, UUID.randomUUID().toString());
        var c = scene.build();
        var seat = site.at(RoadInns.SEAT);
        var keeper = arrive(player, c.getActor(), site.at(RoadInns.KEEPER), "keeper", seat);
        var traveler = arrive(player, c.getCastOrThrow(TRAVELER), site.at(RoadInns.CAPTIVE), "traveler", seat);
        var guest = arrive(player, c.getCastOrThrow(GUEST), site.at(RoadInns.WITNESS), "guest", seat);
        if (keeper.isEmpty() || traveler.isEmpty() || guest.isEmpty() || !events.open(player, road, c)) {
            dismiss(level, c);
            return false;
        }
        if (HumanoidVisitors.ready(traveler.get())) {
            BoundTraveler.keep(traveler.get(), false /* walkedIn */);
        }
        InnTimeline.keeper(keeper.get(), site.origin());
        InnTimeline.traveler(traveler.get());
        RoadInns.get(level).assign(site, c.getActor());
        // 店里三人：掌柜看店会动手，柴房旅人被绑着只求饶，角落的客人先求饶再跑（用户定类前按推荐）。
        String side = KIND + ":" + c.getNumber();
        StoryReactions.assign(keeper.get(), StoryReactions.FIGHTER, side, site.at(RoadInns.KEEPER));
        StoryReactions.assign(traveler.get(), StoryReactions.HELPLESS, side);
        StoryReactions.assign(guest.get(), StoryReactions.PLEADER, side);
        if (HumanoidVisitors.ready(keeper.get())) {
            offer(player, c);
        } else {
            awaiting.add(player.getUUID());
        }
        return true;
    }

    private static Optional<Mob> arrive(ServerPlayer player, String id, BlockPos feet, String name, BlockPos face) {
        // 店里本来有人：站位没人看得见就当场在，看得见（玩家已在前厅）就从门外走进来。
        var actor = HumanoidVisitors.enter(player, UUID.fromString(id),
                text(name.startsWith(STAFF) ? "staff" : name), feet);
        actor.ifPresent(mob -> {
            cast(player, mob);
            // 店家、柴房里的旅人、角落里的客人人物志里各有条目，各有专属皮肤。
            StorySkins.dress(mob, switch (name) {
                case KEEPER -> "inn_keeper";
                case TRAVELER -> "inn_traveler";
                case GUEST -> "inn_guest";
                // 伙计是两张现成的劫道喽啰脸：角落里的客人以后要接这家店，不能同一张脸又冲进来打人。
                case "staff_0" -> "bandit_3";
                default -> "bandit_6";
            });
            mob.lookAt(EntityAnchorArgument.Anchor.EYES, Vec3.atCenterOf(face));
        });
        return actor.map(Mob.class::cast);
    }

    /** 店中演员带上本店标记和拥有者；区块重载时这两个标签随实体存盘。 */
    static void cast(ServerPlayer owner, Mob mob) {
        mob.addTag(TAG);
        mob.addTag(OWNER + owner.getStringUUID());
    }

    // ---- 选项 ----

    void offer(ServerPlayer player, RoadsideCase c) {
        switch (c.getStage()) {
            case MountainEncounters.OPEN -> offerTable(player, c);
            case KNIFE -> {
                player.sendSystemMessage(Component.empty().append(MountainEncounters.button(c, KEY + "slip", SLIP,
                        text("slip.cost"))));
                player.sendSystemMessage(text("fight").withStyle(ChatFormatting.RED));
            }
            default -> { }
        }
    }

    private void offerTable(ServerPlayer player, RoadsideCase c) {
        // 每次报选项都重核可失清单并记下签名；点击时再核一次，对不上只刷新选项。
        var risks = InnGoods.atRisk(player);
        var signatures = InnGoods.signatures(risks);
        var current = c;
        if (!signatures.equals(c.getInn().getAtRiskList())) {
            var inn = c.getInn().toBuilder().clearAtRisk().addAllAtRisk(signatures).build();
            current = c.toBuilder().setInn(inn).build();
            if (!events.update(player, c, current)) {
                return;
            }
        }
        StoryChat.narrate(player, KEY + "opening");
        var choices = Component.empty();
        if (!risks.isEmpty()) {
            choices.append(MountainEncounters.button(current, KEY + "drink", DRINK,
                    text("drink.cost", InnGoods.describe(risks)))).append("  ");
        }
        choices.append(MountainEncounters.button(current, KEY + "pretend", PRETEND, text("pretend.cost")));
        player.sendSystemMessage(choices);
        player.sendSystemMessage(text("overturn").withStyle(ChatFormatting.RED));
    }

    Optional<Component> choose(ServerPlayer player, RoadsideCase c, int option) {
        if (player.isCreative()) {
            return Optional.empty();
        }
        if (c.getStage().equals(KNIFE) && option == SLIP) {
            return events.update(player, c, c.toBuilder().setStage(SLIPPING).build())
                    ? Optional.of(Component.empty()) : Optional.empty();
        }
        if (c.getStage().equals(CAPTIVE) && c.getInn().getTaken() && (option == HEARD || option == KNEW)) {
            return answer(player, c, option);
        }
        var keeper = MountainEncounters.actor(player, c.getActor()).filter(mob -> MountainEncounters.near(player, mob));
        if (!c.getStage().equals(MountainEncounters.OPEN) || keeper.isEmpty()) {
            return Optional.empty();
        }
        if (option == PRETEND) {
            var inn = c.getInn().toBuilder().setRoute("pretend").build();
            return events.update(player, c, c.toBuilder().setStage(SLUMPED).setInn(inn).build())
                    ? Optional.of(text("slumped")) : Optional.empty();
        }
        if (option != DRINK) {
            return Optional.empty();
        }
        var risks = InnGoods.atRisk(player);
        if (risks.isEmpty() || !InnGoods.signatures(risks).equals(c.getInn().getAtRiskList())) {
            offer(player, c);
            return Optional.of(Component.empty());
        }
        var inn = c.getInn().toBuilder().setRoute("drink").build();
        var next = c.toBuilder().setStage(DRINKING).setInn(inn).build();
        if (!events.update(player, c, next)) {
            return Optional.empty();
        }
        drink(player, next);
        return Optional.of(Component.empty());
    }

    // ---- 喝下这碗酒 ----

    private void drink(ServerPlayer player, RoadsideCase c) {
        // 坏签先把清单上的原栈存进托管匣，回执落盘后才睡；好签店家画路，藏点放好再告知。
        if (c.getRoll() < DRINK_GOOD && !c.getInn().getTaken()) {
            if (trail(player, c, false)) {
                StoryChat.narrate(player, KEY + "toasted");
            }
            return;
        }
        var money = CurrencyService.get(player.level().getServer());
        var steal = operation(player, c, "steal");
        if (money.receipt(steal).isEmpty()) {
            // 清单上的东西在受理和落账之间变了：退回桌前重新核，不睡、不偷。
            var risks = InnGoods.atRisk(player);
            if (!InnGoods.signatures(risks).equals(c.getInn().getAtRiskList())) {
                events.update(player, c, c.toBuilder().setStage(MountainEncounters.OPEN).build());
                return;
            }
            try {
                money.items().deposit(steal, money.player(player), till(player, c, "stolen"), InnGoods.stacks(risks));
            } catch (TradeRejected rejected) {
                events.update(player, c, c.toBuilder().setStage(MountainEncounters.OPEN).build());
                return;
            }
        }
        var inn = c.getInn().toBuilder()
                .setStolen(true)
                .setSleepUntil(player.level().getGameTime() + SLEEP)
                .build();
        if (events.update(player, c, c.toBuilder().setStage(ASLEEP).setInn(inn).build())) {
            StoryChat.narrate(player, KEY + "drowsy");
            MountainEncounters.actor(player, c.getActor()).ifPresent(mob -> HumanoidVisitors.withdraw(mob,
                    player.getUUID()));
        }
    }

    private boolean trail(ServerPlayer player, RoadsideCase c, boolean stolen) {
        var level = player.level();
        var inns = RoadInns.get(level);
        var site = inns.inn(c.getInn().getInn());
        if (site.isEmpty()) {
            return false;
        }
        var cache = inns.placeCache(level, site.get(), c.getActor());
        if (cache.isEmpty()) {
            return false;
        }
        if (!stolen) {
            CurrencyService.get(level.getServer()).items().stock(till(player, c, "cache"), InnGoods.cacheGoods());
        }
        var inn = c.getInn().toBuilder().setCache(cache.get().origin().asLong()).build();
        return events.update(player, c, c.toBuilder().setStage(TRAIL).setInn(inn).build());
    }

    // ---- 出手 ----

    private void strike(ServerPlayer player, Mob mob) {
        if (!player.isAlive() || player.isSpectator() || player.isCreative()) {
            return;
        }
        events.current(player).filter(c -> c.hasInn() && c.getActor().equals(mob.getStringUUID()))
                .ifPresent(c -> {
                    if (c.getStage().equals(MountainEncounters.OPEN)) {
                        overturn(player, c, mob);
                    } else if (c.getStage().equals(KNIFE)) {
                        fight(player, c, mob);
                    }
                });
    }

    private void overturn(ServerPlayer player, RoadsideCase c, Mob keeper) {
        // 掀桌：本人当面向掌柜出手才成立。翻桌是一并的演出，好签放出柴房旅人，坏签只让在场见证者传闲话。
        var level = player.level();
        var site = RoadInns.get(level).inn(c.getInn().getInn());
        var inn = c.getInn().toBuilder().setRoute("overturn").setAttacker(player.getStringUUID());
        // 灰模的桌是云杉台阶，Gemini 搭的三栋各不相同：桌那格有东西就掀，收场时照模板放回去。
        if (site.isPresent() && !level.getBlockState(site.get().at(RoadInns.TABLE)).isAir()
                && !c.getInn().getTableTipped()) {
            var tipped = Blocks.SPRUCE_TRAPDOOR.defaultBlockState().setValue(TrapDoorBlock.OPEN, true /* open */);
            level.setBlock(site.get().at(RoadInns.TABLE), tipped, Block.UPDATE_CLIENTS);
            level.setBlock(site.get().at(RoadInns.BOWL), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            inn.setTableTipped(true);
        }
        if (c.getRoll() < OVERTURN_GOOD || c.getInn().getTaken()) {
            if (events.update(player, c, c.toBuilder().setStage(CAPTIVE).setInn(inn).build())) {
                site.ifPresent(found -> openDoor(level, found.at(RoadInns.SHED_DOOR)));
                StoryChat.narrate(player, KEY + "captive");
            }
            return;
        }
        var witnesses = witnesses(player, c, keeper);
        for (var witness : witnesses) {
            witness.getGossips().add(player.getUUID(), GossipType.MINOR_NEGATIVE, GOSSIP);
        }
        inn.addAllWitnesses(witnesses.stream().map(Villager::getStringUUID).toList()).setGossiped(true);
        events.end(player, c.toBuilder().setInn(inn).build(), "innocent", "", 0);
    }

    private static List<Villager> witnesses(ServerPlayer player, RoadsideCase c, Mob keeper) {
        // 只算此刻真在前厅、看得见本人的村民和客人；掌柜本人和柴房里的旅人不算。
        var box = new AABB(player.blockPosition()).inflate(WITNESS_RANGE);
        String traveler = c.getCastOrDefault(TRAVELER, "");
        return player.level().getEntitiesOfClass(Villager.class, box, villager -> villager.isAlive()
                && villager != keeper && !villager.getStringUUID().equals(traveler) && villager.hasLineOfSight(player));
    }

    private void fight(ServerPlayer player, RoadsideCase c, Mob keeper) {
        // 夜里起身反击：好签店家逃出后门、地窖开放；坏签伙计同次增援，按实际胜、逃、败收场。
        var level = player.level();
        var site = RoadInns.get(level).inn(c.getInn().getInn());
        if (site.isEmpty()) {
            return;
        }
        if (c.getRoll() < FIGHT_GOOD) {
            var money = CurrencyService.get(level.getServer()).items();
            for (int pack = 0; pack < InnGoods.PACKS; pack++) {
                money.stock(till(player, c, "pack_" + pack), InnGoods.packGoods(pack));
            }
            if (events.update(player, c, c.toBuilder().setStage(CELLAR).build())) {
                // 「店家逃出了后门」：是逃，不是走开。
                HumanoidVisitors.flee(keeper, player.getUUID());
                openHatch(level, site.get().at(RoadInns.HATCH));
                StoryChat.narrate(player, KEY + "repelled");
            }
            return;
        }
        var brawl = c.toBuilder().setStage(BRAWL);
        var spots = List.of(RoadInns.STAFF_A, RoadInns.STAFF_B);
        var arrived = new ArrayList<Mob>();
        for (int index = 0; index < spots.size(); index++) {
            String id = UUID.randomUUID().toString();
            var staff = arrive(player, id, site.get().at(spots.get(index)), STAFF + index, site.get().at(RoadInns.SEAT));
            if (staff.isPresent()) {
                staff.get().setItemSlot(EquipmentSlot.MAINHAND,
                        StolenGoods.foe(new ItemStack(Items.WOODEN_SWORD), "inn_staff"));
                brawl.putCast(STAFF + index, id);
                arrived.add(staff.get());
            }
        }
        if (events.update(player, c, brawl.build())) {
            StoryChat.narrate(player, KEY + "staff");
        } else {
            arrived.forEach(Mob::discard);
        }
    }

    // ---- 对话与取物 ----

    private void talk(ServerPlayer player, RoadsideCase c, Mob mob) {
        if (c.getStage().equals(CAPTIVE) && mob.getStringUUID().equals(c.getCastOrDefault(TRAVELER, ""))) {
            if (c.getInn().getTaken() && !c.getInn().getAsked()) {
                ask(player, c);
            } else {
                rescue(player, c);
            }
        } else if (mob.getStringUUID().equals(c.getActor())) {
            offer(player, c);
        }
    }

    /** 陷了几日的人：先问一句，等玩家答。 */
    private void ask(ServerPlayer player, RoadsideCase c) {
        StoryChat.narrate(player, KEY + "missing.captive");
        StoryChat.narrate(player, KEY + "missing.ask");
        player.sendSystemMessage(Component.empty()
                .append(MountainEncounters.button(c, KEY + "missing.option.heard", HEARD,
                        text("missing.option.heard_hint"))).append("  ")
                .append(MountainEncounters.button(c, KEY + "missing.option.knew", KNEW,
                        text("missing.option.knew_hint"))));
    }

    private Optional<Component> answer(ServerPlayer player, RoadsideCase c, int option) {
        var traveler = MountainEncounters.actor(player, c.getCastOrDefault(TRAVELER, ""))
                .filter(mob -> MountainEncounters.near(player, mob));
        if (traveler.isEmpty() || c.getInn().getAsked()) {
            return Optional.empty();
        }
        var inn = c.getInn().toBuilder().setAsked(true).setNightAt(player.level().getGameTime()).build();
        var next = c.toBuilder().setStage(option == KNEW ? ANSWERING : CAPTIVE).setInn(inn).build();
        if (!events.update(player, c, next)) {
            return Optional.empty();
        }
        if (option == KNEW) {
            BoundTraveler.rest(traveler.get());
            return Optional.of(Component.empty());
        }
        StoryChat.narrate(player, KEY + "missing.heard");
        rescue(player, next);
        return Optional.of(Component.empty());
    }

    /** 听了实话的人蹲着没作声；这阵过去才答一句，不翻脸，照样跟着出来。 */
    private void silence(ServerPlayer player, RoadsideCase c) {
        if (player.level().getGameTime() - c.getInn().getNightAt() < SILENCE
                || MountainEncounters.actor(player, c.getCastOrDefault(TRAVELER, "")).isEmpty()) {
            return;
        }
        var next = c.toBuilder().setStage(CAPTIVE).build();
        if (events.update(player, c, next)) {
            StoryChat.narrate(player, KEY + "missing.knew");
            // 背包满了收不下谢钱：停在这里，腾出地方再搭话。
            rescue(player, next);
        }
    }

    private void rescue(ServerPlayer player, RoadsideCase c) {
        // 谢钱是旅人背囊里预留的实钱；预留不到就只放人，不补造钱。
        var purse = new ScenePurse(player, c);
        int thanks = c.getInn().getThanks();
        if (thanks > 0 && !purse.move("thanks_paid", purse.till("thanks"), purse.money.player(player),
                ScenePurse.copper(thanks))) {
            player.sendSystemMessage(text("no_space"));
            return;
        }
        var inn = c.getInn().toBuilder().setRescued(true).build();
        // 收场时先挣开绳子、站起来，再走（BoundTraveler.leave）。
        events.end(player, c.toBuilder().setInn(inn).build(), "rescued", "", 0);
    }

    private InteractionResult claim(ServerPlayer player, ServerLevel level, BlockPos pos) {
        var c = events.current(player).filter(RoadsideCase::hasInn);
        var inns = RoadInns.get(level);
        if (c.isPresent() && c.get().getStage().equals(TRAIL)) {
            var cache = inns.cache(c.get().getInn().getCache());
            if (cache.isPresent() && cache.get().at(RoadInns.BUNDLE).equals(pos)) {
                takeBundle(player, c.get(), level, pos);
                return InteractionResult.SUCCESS;
            }
        }
        if (c.isPresent() && c.get().getStage().equals(CELLAR)) {
            var inn = inns.inn(c.get().getInn().getInn());
            for (int pack = 0; inn.isPresent() && pack < InnGoods.PACKS; pack++) {
                if (inn.get().at(RoadInns.PACKS.get(pack)).equals(pos)) {
                    takePack(player, c.get(), level, pack, pos);
                    return InteractionResult.SUCCESS;
                }
            }
        }
        if (level.getBlockState(pos).is(Blocks.WOOL.brown()) && inns.claimedBySomeoneElse(pos, c.map(RoadsideCase::getActor)
                .orElse(""))) {
            player.sendSystemMessage(text("not_yours"));
            return InteractionResult.SUCCESS;
        }
        return InteractionResult.PASS;
    }

    private void takeBundle(ServerPlayer player, RoadsideCase c, ServerLevel level, BlockPos pos) {
        var money = CurrencyService.get(level.getServer());
        boolean stolen = c.getInn().getStolen();
        var box = till(player, c, stolen ? "stolen" : "cache");
        try {
            money.items().claim(operation(player, c, "claim_cache"), box, money.player(player));
        } catch (TradeRejected rejected) {
            player.sendSystemMessage(text("no_space"));
            return;
        }
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        var inn = c.getInn().toBuilder().setClaimed(true).build();
        events.end(player, c.toBuilder().setInn(inn).build(), stolen ? "recovered" : "cache_found", "", 0);
    }

    private void takePack(ServerPlayer player, RoadsideCase c, ServerLevel level, int pack, BlockPos pos) {
        int bit = 1 << pack;
        if ((c.getInn().getPacksClaimed() & bit) != 0) {
            return;
        }
        var money = CurrencyService.get(level.getServer());
        try {
            money.items().claim(operation(player, c, "claim_pack_" + pack), till(player, c, "pack_" + pack),
                    money.player(player));
        } catch (TradeRejected rejected) {
            player.sendSystemMessage(text("no_space"));
            return;
        }
        level.setBlock(pos, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
        int claimed = c.getInn().getPacksClaimed() | bit;
        var next = c.toBuilder().setInn(c.getInn().toBuilder().setPacksClaimed(claimed).build()).build();
        if (claimed == (1 << InnGoods.PACKS) - 1) {
            events.end(player, next, "cellar_emptied", "", 0);
        } else if (events.update(player, c, next)) {
            player.sendSystemMessage(text("pack_taken"));
        }
    }

    // ---- 每刻续场 ----

    boolean tick(ServerPlayer player, RoadsideCase c) {
        var level = player.level();
        if (level.dimension() != Level.OVERWORLD) {
            return true;
        }
        // 柴房旅人是走进柴房的：到了再绑着坐下。
        MountainEncounters.actor(player, c.getCastOrDefault(TRAVELER, ""))
                .ifPresent(mob -> {
                    if (c.getInn().getAsked()) {
                        BoundTraveler.rest(mob);
                    } else {
                        BoundTraveler.keep(mob, true /* walkedIn */);
                    }
                });
        if (c.getStage().equals(ANSWERING) && nearInn(player, c, FLEE * 2)) {
            silence(player, c);
            return true;
        }
        switch (c.getStage()) {
            case MountainEncounters.OPEN, SLUMPED, KNIFE -> {
                if (!inFrontRoom(player, c) || !player.isAlive()) {
                    events.end(player, c, "left", "", 0);
                } else if (c.getStage().equals(MountainEncounters.OPEN)) {
                    if (awaiting.contains(player.getUUID()) && MountainEncounters.actor(player, c.getActor())
                            .filter(HumanoidVisitors::ready).isPresent()) {
                        awaiting.remove(player.getUUID());
                        offer(player, c);
                    }
                    reserveThanks(player, c);
                } else if (c.getStage().equals(SLUMPED)) {
                    night(player, c);
                } else {
                    MountainEncounters.actor(player, c.getActor()).ifPresent(mob -> mob.lookAt(
                            EntityAnchorArgument.Anchor.EYES, player.position()));
                }
            }
            case DRINKING -> {
                if (level.getGameTime() % LoneStarRoad.SECOND == 0) {
                    drink(player, c);
                }
            }
            case ASLEEP -> sleep(player, c);
            case SLIPPING -> slip(player, c);
            case BRAWL -> brawl(player, c);
            case CELLAR, CAPTIVE, ANSWERING -> {
                if (!nearInn(player, c, FLEE * 2)) {
                    events.end(player, c, c.getStage().equals(CELLAR) ? "cellar_left" : "left", "", 0);
                }
            }
            default -> { }
        }
        return true;
    }

    private void reserveThanks(ServerPlayer player, RoadsideCase c) {
        // 旅人背囊里的铜钱就绪后，预留实际有的那些（至多一小把）作谢钱。
        if (c.getInn().getThanks() > 0) {
            return;
        }
        var traveler = MountainEncounters.actor(player, c.getCastOrDefault(TRAVELER, ""));
        if (traveler.isEmpty()) {
            return;
        }
        var purse = new ScenePurse(player, c);
        int carried;
        try {
            carried = purse.money.merchant(traveler.get()).contents().stream()
                    .filter(stack -> net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem())
                            .equals(COPPER)).mapToInt(ItemStack::getCount).sum();
        } catch (TradeRejected notReady) {
            return;
        }
        int thanks = Math.min(carried, THANKS_CAP);
        if (thanks > 0 && purse.move("thanks", purse.money.merchant(traveler.get()), purse.till("thanks"),
                ScenePurse.copper(thanks))) {
            events.update(player, c, c.toBuilder().setInn(c.getInn().toBuilder().setThanks(thanks).build()).build());
        }
    }

    private void night(ServerPlayer player, RoadsideCase c) {
        long time = Math.floorMod(player.level().getOverworldClockTime(), MountainEncounters.DAY);
        if (time < LATE && time >= LastRequest.DUSK) {
            return;
        }
        var keeper = MountainEncounters.actor(player, c.getActor());
        if (keeper.isEmpty()) {
            return;
        }
        var inn = c.getInn().toBuilder().setNightAt(player.level().getGameTime()).build();
        var next = c.toBuilder().setStage(KNIFE).setInn(inn).build();
        if (events.update(player, c, next)) {
            keeper.get().setItemSlot(EquipmentSlot.MAINHAND,
                    StolenGoods.foe(new ItemStack(Items.IRON_SWORD), "inn_keeper"));
            StoryChat.narrate(player, KEY + "night");
            offer(player, next);
        }
    }

    private void sleep(ServerPlayer player, RoadsideCase c) {
        // 昏睡只锁输入，不改身体；重登后按保存的醒来时刻续锁。醒来才放藏点和车辙。
        var service = TechniqueFabric.service();
        if (player.level().getGameTime() < c.getInn().getSleepUntil()) {
            if (service.staggerRemainingMillis(player.getUUID(), TechniqueService.StaggerKind.HOLD) <= 0) {
                service.stagger(player.getUUID(), new TechniqueService.Stagger(LOCK_MILLIS, 0,
                        TechniqueService.StaggerKind.HOLD));
            }
            return;
        }
        service.releaseStagger(player.getUUID(), TechniqueService.StaggerKind.HOLD);
        if (player.level().getGameTime() % LoneStarRoad.SECOND == 0 && trail(player, c, true)) {
            StoryChat.narrate(player, KEY + "robbed");
            // 那包东西找不找得回来另说，这家店是什么店已经知道了。
            if (!c.getInn().getTaken()) {
                InnTimeline.record(player, c, InnTimeline.SLIPPED);
            }
        }
    }

    private void slip(ServerPlayer player, RoadsideCase c) {
        var site = RoadInns.get(player.level()).inn(c.getInn().getInn());
        if (site.isEmpty()) {
            return;
        }
        var door = Vec3.atBottomCenterOf(site.get().at(RoadInns.BACK_DOOR));
        var yard = Vec3.atBottomCenterOf(site.get().at(RoadInns.YARD));
        if (player.position().closerThan(door, DOOR_REACH) || player.position().closerThan(yard, DOOR_REACH)) {
            events.end(player, c, "slipped", "", 0);
        } else if (!nearInn(player, c, FLEE)) {
            events.end(player, c, "left", "", 0);
        }
    }

    private void brawl(ServerPlayer player, RoadsideCase c) {
        // 胜负只看实际在场的人：任何一名演员没载入就先等，不把卸载当成倒下或逃走。
        var level = player.level();
        var foes = new ArrayList<Mob>();
        for (var id : brawlers(c)) {
            if (c.getInn().getFallenList().contains(id)) {
                continue;
            }
            var actor = MountainEncounters.actor(player, id);
            if (actor.isEmpty()) {
                return;
            }
            if (actor.get().getHealth() > actor.get().getMaxHealth() * ROUT) {
                foes.add(actor.get());
            }
        }
        if (player.getHealth() <= player.getMaxHealth() * LOSS) {
            finishBrawl(player, c, "lost");
        } else if (!nearInn(player, c, FLEE)) {
            finishBrawl(player, c, "fled");
        } else if (foes.isEmpty()) {
            finishBrawl(player, c, "won");
        } else {
            foes.forEach(mob -> HumanoidVisitors.engage(mob, player));
        }
    }

    private void finishBrawl(ServerPlayer player, RoadsideCase c, String outcome) {
        var inn = c.getInn().toBuilder().setFight(outcome).build();
        for (var id : brawlers(c)) {
            MountainEncounters.actor(player, id).ifPresent(HumanoidVisitors::restrain);
        }
        events.end(player, c.toBuilder().setInn(inn).build(), "brawl_" + outcome, "", 0);
    }

    void fell(ServerPlayer player, RoadsideCase c, Mob mob) {
        boolean counts = c.getStage().equals(BRAWL) && brawlers(c).contains(mob.getStringUUID())
                || mob.getStringUUID().equals(c.getActor());
        if (counts
                && !c.getInn().getFallenList().contains(mob.getStringUUID())) {
            var inn = c.getInn().toBuilder().addFallen(mob.getStringUUID()).build();
            events.update(player, c, c.toBuilder().setInn(inn).build());
        }
    }

    void died(ServerPlayer player, RoadsideCase c) {
        if (c.getStage().equals(BRAWL)) {
            finishBrawl(player, c, "lost");
        } else if (!c.getStage().equals(TRAIL) && !c.getStage().equals(ASLEEP) && !c.getStage().equals(DRINKING)) {
            events.end(player, c, "left", "", 0);
        }
    }

    private static List<String> brawlers(RoadsideCase c) {
        var ids = new ArrayList<String>();
        ids.add(c.getActor());
        c.getCastMap().forEach((role, id) -> {
            if (role.startsWith(STAFF)) {
                ids.add(id);
            }
        });
        return ids;
    }

    // ---- 收场 ----

    void close(ServerPlayer player, RoadsideCase c) {
        var level = player.level().getServer().overworld();
        var inns = RoadInns.get(level);
        var site = inns.inn(c.getInn().getInn());
        InnTimeline.closed(player, c);
        // 打赢了，店家和伙计是夺门逃去的；别的收场、别的人照常走开。
        var routed = c.getInn().getFight().equals("won") ? brawlers(c) : List.<String>of();
        for (var id : brawlersAndCast(c)) {
            MountainEncounters.actor(player, id).ifPresent(mob -> {
                mob.removeTag(TAG);
                if (routed.contains(id)) {
                    // 收手时是坐倒的，站起来再逃。
                    mob.setPose(net.minecraft.world.entity.Pose.STANDING);
                    HumanoidVisitors.flee(mob, player.getUUID());
                } else if (id.equals(c.getCastOrDefault(TRAVELER, ""))) {
                    BoundTraveler.leave(mob, player.getUUID());
                } else {
                    HumanoidVisitors.withdraw(mob, player.getUUID());
                }
            });
        }
        if (site.isPresent() && c.getInn().getTableTipped()) {
            level.setBlock(site.get().at(RoadInns.TABLE), RoadInns.original(level, site.get(), RoadInns.TABLE),
                    Block.UPDATE_CLIENTS);
        }
        inns.release(c.getInn().getInn(), c.getActor());
        if (c.getInn().getCache() != 0) {
            inns.releaseCache(c.getInn().getCache(), c.getActor());
        }
        TechniqueFabric.service().releaseStagger(player.getUUID(), TechniqueService.StaggerKind.HOLD);
    }

    private static List<String> brawlersAndCast(RoadsideCase c) {
        var ids = new ArrayList<String>();
        ids.add(c.getActor());
        ids.addAll(c.getCastMap().values());
        return ids;
    }

    private void dismiss(ServerLevel level, RoadsideCase c) {
        for (var id : brawlersAndCast(c)) {
            HumanoidVisitors.depart(level, UUID.fromString(id));
        }
    }

    private void reconcile(Mob mob) {
        // 载入的店中演员若已不属于拥有者的当前案，就照常退场；拥有者不在线时原样等着。
        if (mob.isRemoved()) {
            return;
        }
        owner(mob).filter(player -> events.current(player).filter(c -> c.hasInn() && owns(c, mob)).isEmpty())
                .ifPresent(player -> {
                    mob.removeTag(TAG);
                    BoundTraveler.leave(mob, player.getUUID());
                });
    }

    /** 还在案子里、没收场。 */
    static boolean playing(Mob mob) {
        return mob.entityTags().contains(TAG);
    }

    static Optional<ServerPlayer> owner(Mob mob) {
        return mob.entityTags().stream().filter(tag -> tag.startsWith(OWNER)).findFirst()
                .map(tag -> mob.level().getServer().getPlayerList()
                        .getPlayer(UUID.fromString(tag.substring(OWNER.length()))));
    }

    // ---- 小工具 ----

    private static boolean owns(RoadsideCase c, Mob mob) {
        String id = mob.getStringUUID();
        return c.getActor().equals(id) || c.getCastMap().containsValue(id);
    }

    private static boolean inFrontRoom(ServerPlayer player, RoadsideCase c) {
        return RoadInns.get(player.level()).inn(c.getInn().getInn())
                .filter(site -> site.inFrontRoom(player.blockPosition())).isPresent();
    }

    private static boolean nearInn(ServerPlayer player, RoadsideCase c, int distance) {
        return RoadInns.get(player.level()).inn(c.getInn().getInn())
                .filter(site -> site.at(RoadInns.TABLE).closerThan(player.blockPosition(), distance)).isPresent();
    }

    private static void openDoor(ServerLevel level, BlockPos lower) {
        var state = level.getBlockState(lower);
        if (state.hasProperty(net.minecraft.world.level.block.DoorBlock.OPEN)) {
            level.setBlock(lower, state.setValue(net.minecraft.world.level.block.DoorBlock.OPEN, true),
                    Block.UPDATE_ALL);
        }
    }

    private static void openHatch(ServerLevel level, BlockPos hatch) {
        var state = level.getBlockState(hatch);
        if (state.hasProperty(TrapDoorBlock.OPEN)) {
            level.setBlock(hatch, state.setValue(TrapDoorBlock.OPEN, true), Block.UPDATE_ALL);
        }
    }

    static UUID till(ServerPlayer player, RoadsideCase c, String name) {
        return CurrencyService.operationId(player.getUUID(), UUID.fromString(c.getActor()),
                Identifier.fromNamespaceAndPath("meridian_story", "road_inn/" + name), 0);
    }

    static UUID operation(ServerPlayer player, RoadsideCase c, String step) {
        return CurrencyService.operationId(player.getUUID(), UUID.fromString(c.getActor()),
                Identifier.fromNamespaceAndPath("meridian_story", "road_inn_op/" + step), 0);
    }
}
