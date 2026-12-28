package dev.kizuna.meridian.story.fabric;

import dev.kizuna.meridian.humanoid.fabric.HumanoidReactions;
import dev.kizuna.meridian.humanoid.fabric.HumanoidSpeech;
import dev.kizuna.meridian.humanoid.fabric.HumanoidVisitors;
import dev.kizuna.meridian.humanoid.server.CrisisRules;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.GraveKeeper;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.LineState;
import dev.kizuna.meridian.story.protocol.pb.StoryMessages.Progress;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.RandomSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

final class GraveVisits {
    static final String ORIGIN = "meridian_story:grave_keeper";
    static final String LINE = "meridian_story:grave_friend";
    static final int VIGIL = 20 * 20;
    static final int DRAW = 30 * 20;
    private static final int RADIUS = 24;
    private static final int ELEVATION = 8;
    private static final long VISIT_SALT = 0x9E3779B9L;
    private static final int VISITOR_PERCENT = 35;
    private static final int PERCENT = 100;
    private static final long ABSENCE = 5 * CrisisRules.DAY_TICKS;
    // 冢边的周前辈：能打伤打死（用户 12-18），挨打放下背手还手，一趟来访只开口一次。
    static final String FRIEND = "meridian_story.grave_friend";
    // 死了或被清掉的这一趟记成散场，等下一趟抽签再来，不在原地另生一个；被玩家打死的不再来。
    static final String DEPARTED = "departed";
    /** 人物页上「弑友」那一笔的缘由键。 */
    static final String FRIEND_SLAIN = "friend.slain";
    private record Stay(long firstTick, long enteredOnline, long lastOnlineTick) { }

    private final Map<UUID, Stay> arrived = new HashMap<>();
    private final StoryStore store;
    private final RivalVisit rival;
    private final StoryBodies bodies = new StoryBodies();
    private final Set<UUID> spoken = new HashSet<>();
    /** 这一趟回冢里刚首次祭扫过、离冢时要问江湖路取向的人（只记在内存里；崩服丢了照旧能在村钟补选）。 */
    private final Set<UUID> pathAfterVigil = new HashSet<>();
    static final String LOCATED = "story.meridian_story.tomb.located";
    /** 还没告诉他剑冢在哪边的人（只记在内存里；重进时冢址已定的看路引和「江湖」窗）。 */
    private final Set<UUID> untold = new HashSet<>();

    GraveVisits(StoryStore store, RivalVisit rival) {
        this.store = store;
        this.rival = rival;
    }

    void register() {
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) -> {
            if (entity.entityTags().contains(FRIEND) && entity instanceof Mob friend
                    && source.getEntity() instanceof ServerPlayer player) {
                struck(player, friend);
            }
            return true;
        });
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            // 他背囊里的随身钱财先清掉，死了不掉铜钱（用户 12-02：刷钱）。
            if (entity instanceof Mob friend && friend.entityTags().contains(FRIEND)) {
                StoryLoot.strip(friend);
            }
            return true;
        });
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            slain(entity, source.getEntity());
            gone(entity);
        });
        ServerEntityEvents.ENTITY_UNLOAD.register((entity, level) -> {
            if (entity.getRemovalReason() == Entity.RemovalReason.DISCARDED) {
                gone(entity);
            }
        });
    }

    private void struck(ServerPlayer player, Mob friend) {
        // 不再退半步抱臂站着挨（用户 12-15）：放下背手，转身还手。
        StoryPoses.drop(friend, StoryPoses.HANDS_BEHIND);
        StoryPoses.face(friend, player.position());
        if (spoken.add(friend.getUUID())) {
            HumanoidSpeech.SPOKE.invoker().spoke(friend, player,
                    Component.translatable("story.meridian_story.friend.struck"));
        }
        // 用户 12-15：不能站着挨打；还手点到为止，收手后走回冢边。还手由伤害回调起（HumanoidReactions）。
    }

    /**
     * 玩家打死了周前辈（用户 12-18）：永不再来（以后抽签不再出他），长线还没透露的，断刃从他身上掉出来、
     * 当场透露，长线照走；记一笔弑友。不是玩家打的（/kill、虚空、怪）照旧只算这一趟散场。
     */
    private void slain(LivingEntity entity, Entity cause) {
        if (!entity.entityTags().contains(FRIEND) || !(cause instanceof ServerPlayer killer)
                || !(entity.level() instanceof ServerLevel level)) {
            return;
        }
        var host = GraveSite.get(level).hosting(entity.getUUID())
                .map(owner -> level.getServer().getPlayerList().getPlayer(owner)).orElse(null);
        if (host == null) {
            StoryKillings.record(killer, FRIEND_SLAIN, entity.getUUID(), WuxiaDeeds.KILL_FRIEND);
            return;
        }
        var before = store.read(host);
        if (before.isEmpty() || !entity.getUUID().equals(visitor(host, before.get().progress().getGrave()))) {
            return;
        }
        var grave = before.get().progress().getGrave();
        boolean reveal = !before.get().progress().getQuest().getRevealed();
        var marked = grave.toBuilder().setFriendSlain(true);
        if (reveal) {
            marked.setLastFragment(grave.getVisits());
        }
        var next = marked.build();
        boolean changed = store.change(host, view -> {
            var progress = view.progress();
            if (!progress.getGrave().equals(grave)) {
                return progress;
            }
            var updated = reveal ? GraveQuest.reveal(view, grave, next) : progress.toBuilder().setGrave(next).build();
            if (!updated.getGrave().getFriendSlain()) {
                updated = updated.toBuilder().setGrave(next).build();
            }
            return updated;
        });
        if (!changed) {
            return;
        }
        if (killer == host) {
            store.change(host, view -> WuxiaDeeds.slain(view.progress(), FRIEND_SLAIN, entity.getUUID(),
                    WuxiaDeeds.KILL_FRIEND, view.facts().ticks()));
        } else {
            StoryKillings.record(killer, FRIEND_SLAIN, entity.getUUID(), WuxiaDeeds.KILL_FRIEND);
        }
        if (reveal) {
            // 断刃从他身上掉出来，玩家照样拿得到，长线照样往下走。
            var blade = entity.spawnAtLocation(level, GraveItems.gift(GraveItems.FRAGMENT, entity.getStringUUID()));
            if (blade != null) {
                blade.setUnlimitedLifetime();
            }
            GraveQuest.unveilSlain(host);
        }
    }

    private void gone(Entity entity) {
        // 席位还记着他时才是在场被打死或被清掉；冢主离场时自己收走的已先让出席位。
        if (!entity.entityTags().contains(FRIEND) || !(entity.level() instanceof ServerLevel level)) {
            return;
        }
        var site = GraveSite.get(level);
        var host = site.hosting(entity.getUUID()).map(owner -> level.getServer().getPlayerList().getPlayer(owner));
        if (host.isEmpty() || host.get() == null) {
            return;
        }
        var player = host.get();
        store.change(player, view -> {
            var progress = view.progress();
            var grave = progress.getGrave();
            var state = progress.getLinesMap().get(LINE);
            if (!grave.getLot().equals("friend") || state == null || !state.getEnding().isEmpty()
                    || !entity.getUUID().equals(visitor(player, grave))) {
                return progress;
            }
            return progress.toBuilder().putLines(LINE, state.toBuilder().setEnding(DEPARTED).build()).build();
        });
    }

    void trackPosition(ServerPlayer player) {
        if (!arrived.containsKey(player.getUUID())) {
            return;
        }
        var anchor = GraveSite.get(player.level()).anchor();
        if (!player.isAlive() || anchor.isEmpty()
                || !inside(player.level().dimension(), player.blockPosition(), anchor.get())) {
            walkedOut(player);
            leave(player);
        }
    }

    /** 活着走出冢区（不是下线、死亡）：首次祭扫过的这一趟，离冢时问一次江湖路取向（用户 12-04 勾定，走查 4G）。 */
    private void walkedOut(ServerPlayer player) {
        if (player.isAlive() && pathAfterVigil.remove(player.getUUID())) {
            StoryChat.wuxia.afterVigil(player);
        }
    }

    void leave(ServerPlayer player) {
        var stay = arrived.remove(player.getUUID());
        if (stay != null && player.level().getGameTime() - stay.firstTick() >= VIGIL) {
            store.change(player, view -> {
                var progress = view.progress();
                var grave = progress.getGrave();
                if (!grave.getFirstSwept() || grave.getLastVigil() >= stay.lastOnlineTick()) {
                    return progress;
                }
                var departed = grave.toBuilder().setLastVigil(stay.lastOnlineTick()).build();
                return progress.toBuilder().setGrave(departed).build();
            });
        }
        var level = player.level().getServer().overworld();
        var site = level.getDataStorage().get(GraveSite.TYPE);
        if (site != null) {
            site.release(level, player.getUUID());
        }
    }

    void tick(ServerPlayer player, StoryStore.View view) {
        var progress = view.progress();
        if (!ORIGIN.equals(view.facts().origin()) || !player.isAlive() || player.isSpectator()) {
            if (progress.hasGrave()) {
                leave(player);
            }
            if (progress.hasGrave() || progress.getFate().getGrievingUntil() > 0
                    || progress.getRoadside().getMountainHistoryMap().values().stream().anyMatch(c -> c.hasBequest())) {
                reconcileMood(player, view, GraveMood.Mood.AT_PEACE);
            }
            return;
        }
        var level = player.level().getServer().overworld();
        var site = GraveSite.get(level);
        site.want(level);
        StoryStore.View registered;
        if (progress.hasGrave()) {
            registered = view;
        } else {
            var initial = GraveKeeper.newBuilder()
                    .setSwordSerial(UUID.randomUUID().toString())
                    .setLastVigil(view.facts().ticks())
                    .build();
            if (!put(player, view, initial)) {
                return;
            }
            registered = store.read(player).orElseThrow();
            untold.add(player.getUUID());
        }
        tell(player, site);
        var supplied = deliver(player, registered);
        site.anchor().ifPresentOrElse(stone -> keepVigil(player, supplied, site, stone),
                () -> reconcileMood(player, supplied, GraveMood.Mood.AT_PEACE));
    }

    /** 刚选了这个出身、或来的时候冢址还没定的，冢址一定就告诉他一句在哪边。 */
    private void tell(ServerPlayer player, GraveSite site) {
        var stone = site.located();
        if (stone.isEmpty()) {
            untold.add(player.getUUID());
        } else if (player.level().dimension() == Level.OVERWORLD && untold.remove(player.getUUID())) {
            player.sendSystemMessage(Component.translatable(LOCATED,
                    JianghuBearings.way(player.blockPosition(), stone.get())).withStyle(ChatFormatting.YELLOW));
        }
    }

    void clear() {
        untold.clear();
    }

    private void keepVigil(ServerPlayer player, StoryStore.View view, GraveSite site, BlockPos stone) {
        var grave = view.progress().getGrave();
        long now = view.facts().ticks();
        var mood = GraveMood.Mood.AT_PEACE;
        var location = player.getUUID();
        var previous = arrived.get(location);
        long clock = player.level().getGameTime();
        if (now - grave.getLastVigil() >= ABSENCE && (previous == null || clock - previous.firstTick() < VIGIL)) {
            mood = GraveMood.Mood.HOMESICK;
        }
        reconcileMood(player, view, mood);
        if (!inside(player.level().dimension(), player.blockPosition(), stone)) {
            walkedOut(player);
            leave(player);
            return;
        }
        long entered = clock;
        long enteredOnline = now;
        if (previous != null) {
            enteredOnline = previous.enteredOnline();
            entered = previous.firstTick();
        }
        arrived.put(location, new Stay(entered, enteredOnline, now));
        long stay = clock - entered;
        if (stay >= VIGIL && (!grave.getFirstSwept() || grave.getLastVigil() < enteredOnline
                || mood == GraveMood.Mood.HOMESICK)) {
            var swept = grave.toBuilder()
                    .setFirstSwept(true /* firstSwept */)
                    .setLastVigil(now)
                    .build();
            if (put(player, view, swept)) {
                StoryChat.narrate(player, "story.meridian_story.tomb.swept");
                if (!grave.getFirstSwept()) {
                    pathAfterVigil.add(player.getUUID());
                }
            }
            return;
        }
        visit(player, view, site, stay, enteredOnline);
    }

    void reconcileMood(ServerPlayer player, StoryStore.View view, GraveMood.Mood grave) {
        var mood = grave;
        if (grave == GraveMood.Mood.AT_PEACE && view.progress().getFate().getGrievingUntil() > view.facts().ticks()) {
            mood = GraveMood.Mood.BEREAVED;
        }
        if (mood == GraveMood.Mood.AT_PEACE && BequestPromise.overdue(view.progress(), view.facts().ticks())) {
            mood = GraveMood.Mood.OVERDUE;
        }
        GraveMood.reconcile(player, bodies, view.body(), mood);
    }

    static boolean inside(net.minecraft.resources.ResourceKey<Level> dimension, BlockPos feet, BlockPos stone) {
        long dx = (long) feet.getX() - stone.getX();
        long dz = (long) feet.getZ() - stone.getZ();
        return dimension.equals(Level.OVERWORLD) && dx * dx + dz * dz <= RADIUS * RADIUS
                && Math.abs(feet.getY() - stone.getY()) <= ELEVATION;
    }

    private StoryStore.View deliver(ServerPlayer player, StoryStore.View view) {
        // 初选与重登共用同一份领取进度。旧档投递到路引为止，继续核对两份独立卷据。
        var grave = view.progress().getGrave();
        if (grave.getDelivered() >= GraveItems.GIFTS.size() && grave.getUpperReceived() && grave.getLowerReceived()) {
            return view;
        }
        var equipped = deliverHeirlooms(player, view);
        return deliverScrolls(player, equipped);
    }

    private StoryStore.View deliverHeirlooms(ServerPlayer player, StoryStore.View view) {
        var grave = view.progress().getGrave();
        var current = view;
        String serial = grave.getSwordSerial();
        var inventory = player.getInventory();
        for (int index = grave.getDelivered(); index < GraveItems.GIFTS.size(); index++) {
            var item = GraveItems.GIFTS.get(index);
            var stack = GraveItems.gift(item, serial);
            var next = current.progress().getGrave().toBuilder().setDelivered(index + 1).build();
            boolean present = inventory.contains(held -> GraveItems.bound(held, item, serial));
            if (!issue(player, current, next, stack, present ? Delivery.CARRIED : Delivery.MISSING)) {
                break;
            }
            current = store.read(player).orElseThrow();
        }
        return current;
    }

    private StoryStore.View deliverScrolls(ServerPlayer player, StoryStore.View view) {
        var current = view;
        var inventory = player.getInventory();
        for (var scroll : GraveItems.Scroll.values()) {
            var grave = current.progress().getGrave();
            if (scroll.received(grave)) {
                continue;
            }
            var item = scroll.item();
            boolean present = inventory.contains(stack -> stack.is(item));
            var delivery = present ? Delivery.CARRIED : Delivery.MISSING;
            if (issue(player, current, scroll.mark(grave), item.getDefaultInstance(), delivery)) {
                current = store.read(player).orElseThrow();
            }
        }
        return current;
    }

    private enum Delivery { CARRIED, MISSING }

    private boolean issue(ServerPlayer player, StoryStore.View view, GraveKeeper next,
                          ItemStack stack, Delivery delivery) {
        // 单个主线程回调内核销个人凭据并放入已确认的空格，满包和提交失败都可重试。
        var inventory = player.getInventory();
        int slot = inventory.getFreeSlot();
        if (delivery == Delivery.MISSING && slot < 0 || !put(player, view, next)) {
            return false;
        }
        if (delivery == Delivery.MISSING) {
            inventory.setItem(slot, stack);
        }
        return true;
    }

    private boolean put(ServerPlayer player, StoryStore.View before, GraveKeeper next) {
        var expected = before.progress().getGrave();
        return store.change(player, current -> {
            var progress = current.progress();
            if (!ORIGIN.equals(current.facts().origin()) || !progress.getGrave().equals(expected)) {
                return progress;
            }
            return progress.toBuilder().setGrave(next).build();
        });
    }

    private void visit(ServerPlayer player, StoryStore.View view, GraveSite site, long stay, long enteredAt) {
        // 陈恪不走抽签：这次回冢他在场时，空坪归他，旧识和抽签都等下次。
        if (rival.visit(player, view, site, enteredAt)) {
            return;
        }
        var grave = view.progress().getGrave();
        var level = player.level();
        var state = view.progress().getLinesMap().get(LINE);
        if (state != null && !state.getEnding().isEmpty()) {
            if (state.getEnding().equals("welcomed") && grave.getLot().equals("friend")
                    && grave.getLastFragment() < grave.getVisits()) {
                // 先交断刃再送客：长线还没透露时，他得站在跟前把那句话说出来。
                awardFragment(player, view, grave);
                site.release(level, player.getUUID());
                return;
            }
            site.release(level, player.getUUID());
        }
        if (grave.getLot().equals("friend") && state != null && state.getEnding().isEmpty() && !grave.getFriendSlain()) {
            var guest = visitor(player, grave);
            if (site.receive(level, player.getUUID(), guest)) {
                // 周前辈背着手站在冢边。
                // 冢边有人看得见就从远处走来，不当面冒出来（用户 12-15）。
                HumanoidVisitors.enter(player, guest, Component.translatable("story.meridian_story.friend.name"),
                                site.guest())
                        .ifPresent(friend -> {
                            StorySkins.dress(friend, "friend_zhou");
                            StoryReactions.assign(friend, StoryReactions.ELDER, LINE, site.guest());
                            // 每次巡看都会拿回同一个在场的旧识；只在他头一回挂上标记、真正到场那一刻说一句旁白（走查 D19）。
                            // 走上前说话时另有一句 friend.approach。
                            if (friend.addTag(FRIEND)) {
                                StoryChat.narrate(player, "story.meridian_story.friend.scene");
                            }
                            // 走到了、也没在还手或走回来的时候，才背着手站好。
                            if (HumanoidVisitors.ready(friend) && !HumanoidReactions.busy(friend)) {
                                StoryPoses.pose(friend, StoryPoses.HANDS_BEHIND);
                            }
                        });
            }
            return;
        }
        long now = view.facts().ticks();
        if (stay < DRAW || grave.getVisits() > 0 && (grave.getLastDraw() >= enteredAt
                || now - grave.getLastDraw() < CrisisRules.DAY_TICKS)) {
            return;
        }
        int visit = Math.incrementExact(grave.getVisits());
        String lot = lot(player, site, visit);
        // 周前辈死在玩家手里：本该是他来的这一趟，冢旁只多一座新坟（用户 12-18；旁白待 Gemini）。
        boolean mourned = lot.equals("friend") && grave.getFriendSlain();
        if (mourned) {
            lot = "quiet";
        }
        var next = grave.toBuilder()
                .setVisits(visit)
                .setLastDraw(now)
                .setLot(lot)
                .build();
        if (store.change(player, current -> draw(current, grave, next)) && mourned) {
            StoryChat.narrate(player, "story.meridian_story.friend.grave");
        }
    }

    private void awardFragment(ServerPlayer player, StoryStore.View view, GraveKeeper grave) {
        String claim = visitor(player, grave).toString();
        var inventory = player.getInventory();
        if (!inventory.contains(stack -> GraveItems.bound(stack, GraveItems.FRAGMENT, claim))
                && (inventory.getFreeSlot() < 0 || !inventory.add(GraveItems.gift(GraveItems.FRAGMENT, claim)))) {
            return;
        }
        var handed = grave.toBuilder().setLastFragment(grave.getVisits()).build();
        if (view.progress().getQuest().getRevealed()) {
            put(player, view, handed);
            return;
        }
        // 长线的透露：头一回在他手里接过断刃，豁口里那点陈垢和他一句含糊话，把养父的死因悬起来。
        // 交断刃、记透露、开起村里那桩旧闻，三样在同一次改动里落定，演一次就不再演。
        if (store.change(player, current -> GraveQuest.reveal(current, grave, handed))) {
            GraveQuest.unveil(player, player.level().getEntity(visitor(player, grave)));
        }
    }

    static String lot(ServerPlayer player, GraveSite site, int visit) {
        var owner = player.getUUID();
        long seed = player.level().getSeed() ^ site.guest().asLong() ^ owner.getMostSignificantBits()
                ^ owner.getLeastSignificantBits() ^ Integer.toUnsignedLong(visit) * VISIT_SALT;
        return lot(RandomSource.create(seed).nextInt(PERCENT));
    }

    static String lot(int roll) {
        if (roll < VISITOR_PERCENT) {
            return "friend";
        }
        return "quiet";
    }

    private static Progress draw(StoryStore.View view, GraveKeeper before, GraveKeeper next) {
        var progress = view.progress();
        if (!before.equals(progress.getGrave())) {
            return progress;
        }
        var update = progress.toBuilder().setGrave(next);
        if (next.getLot().equals("friend")) {
            long now = view.facts().ticks();
            var meeting = LineState.newBuilder()
                    .setStartedAt(now)
                    .setEnteredAt(now)
                    .setRevision(next.getVisits())
                    .setChapter("meeting")
                    .build();
            update.putLines(LINE, meeting);
        }
        return update.build();
    }

    static boolean recipient(StoryStore.View view, ServerPlayer player, LivingEntity actor) {
        var grave = view.progress().getGrave();
        var site = GraveSite.get(player.level());
        return grave.getLot().equals("friend") && actor.getUUID().equals(visitor(player, grave))
                && site.anchor().filter(pos -> inside(player.level().dimension(), actor.blockPosition(), pos))
                        .isPresent();
    }

    static UUID visitor(ServerPlayer player, GraveKeeper grave) {
        String id = ORIGIN + "/" + player.getStringUUID() + "/" + grave.getVisits();
        return UUID.nameUUIDFromBytes(id.getBytes(StandardCharsets.UTF_8));
    }
}
