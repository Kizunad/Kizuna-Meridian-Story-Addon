package dev.kizuna.meridian.story.fabric;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Mob;

/**
 * 来客登记：别的附属（比如贡献者人物库 meridian_contributors）把有名有姓的人物交给剧情，剧情在自己定的场合里让他们出场，
 * 也可以放进群演池、或绑到某条剧情的某个角色。登记只增不删，在模组初始化时做（服务端、客户端两边都会调，皮肤两边都要认）。
 *
 * <p>一位来客只是数据：ID、名字的翻译键、皮肤、身份（性别、年纪）、能出场的场合（每处的几率、隔几天、台词前缀和分组）、
 * 群演池权重、绑定的角色。台词键的约定见 {@link Occasion}。
 */
public final class StoryCast {
    /** 夜里玩家在野外亲手生的篝火：坐一阵，有时会有人从暗处走来坐到火的斜对面，说一两句，天亮前走掉。 */
    public static final String NIGHT_CAMPFIRE = "meridian_story:night_campfire";
    private static final Set<String> OCCASIONS = Set.of(NIGHT_CAMPFIRE);
    private static final Set<String> SEXES = Set.of("男", "女");
    private static final Set<String> AGES = Set.of("少", "壮", "老");
    private static final int PERCENT = 100;
    /** 来客身份的实体标签前缀，后面接来客 ID：认得出是哪一位（篝火来客、群演、绑定的角色都打）。 */
    static final String TAG_ID = "meridian_story.cast.";

    private static final Map<String, WalkOn> WALK_ONS = new ConcurrentHashMap<>();
    /** 「剧情 ID/角色名」→ 来客 ID。 */
    private static final Map<String, String> ROLES = new ConcurrentHashMap<>();

    private StoryCast() { }

    /**
     * 一处场合的出场规则。{@code lines} 是台词键前缀；见面次数按 {@code groups} 分组（每组从第几次见面算起、这一组有几句搭话），
     * 第 g 组（从 1 数）读 {@code <lines>.<g>.arrive|greet|talk.<n>|leave|gone}，哪一组都用的读
     * {@code <lines>.any.flee|flee_narr|busy}。arrive、gone、flee_narr 是旁白，其余是他说的话。{@code gift} 是处熟了送的东西
     * （见 {@link Gift}），有就多一句 {@code <lines>.any.gift}（他递东西时说的）；空是不送。
     */
    public record Occasion(String at, int chance, int restDays, String lines, List<Group> groups, Optional<Gift> gift) {
        public Occasion {
            groups = List.copyOf(groups);
        }

        /** 不送东西的场合。 */
        public Occasion(String at, int chance, int restDays, String lines, List<Group> groups) {
            this(at, chance, restDays, lines, groups, Optional.empty());
        }

        /** 第 {@code visit} 次见面（从 1 数）用第几组，从 1 数。 */
        public int group(int visit) {
            int found = 1;
            for (int i = 0; i < groups.size(); i++) {
                if (visit >= groups.get(i).from()) {
                    found = i + 1;
                }
            }
            return found;
        }

        public String key(int group, String part) {
            return lines + "." + group + "." + part;
        }

        public String any(String part) {
            return lines + ".any." + part;
        }

        /** 这一处要的全部台词键（登记方可拿去核对中英两份 lang 都有）。 */
        public List<String> keys() {
            var keys = new ArrayList<String>();
            for (int g = 1; g <= groups.size(); g++) {
                for (String part : List.of("arrive", "greet", "leave", "gone")) {
                    keys.add(key(g, part));
                }
                for (int n = 1; n <= groups.get(g - 1).talk(); n++) {
                    keys.add(key(g, "talk." + n));
                }
            }
            for (String part : List.of("flee", "flee_narr", "busy")) {
                keys.add(any(part));
            }
            if (gift.isPresent()) {
                keys.add(any("gift"));
            }
            return keys;
        }
    }

    /** 见面分组：从第 {@code from} 次见面起用这一组，组里有 {@code talk} 句搭话。 */
    public record Group(int from, int talk) { }

    /**
     * 处熟了送玩家一样东西，一辈子一次：第 {@code from} 次见面起（对他动过手就从那次以后重新数），坐着说过话、玩家再搭话时，
     * 他做 {@code gesture} 这个手势把 {@code item} 递过来。时刻都从手势起算、按刻：{@code show} 东西出现在他副手，
     * {@code give} 交到玩家手里，{@code length} 手势做完。手势空串就只说话不比划。
     */
    public record Gift(int from, String item, String gesture, int show, int give, int length) { }

    /** 绑定：某条剧情（RoadShow 的场次 ID）的某个角色由这位来演，换皮、换名，台词仍是剧情自己的。 */
    public record Role(String story, String role) { }

    /**
     * 一位来客。{@code name} 是名字的翻译键；{@code skin} 是已在 {@link StorySkins#register} 登记过的皮肤 ID；
     * {@code sex} 男/女、{@code age} 少/壮/老；{@code poolWeight} 为 0 不进群演池，1 和池里一张自带皮肤同样常见；
     * {@code actions} 是他自己的动作（见 {@link Actions}）。
     */
    public record WalkOn(String id, String name, String skin, String sex, String age, List<Occasion> occasions,
                         int poolWeight, List<Role> roles, Actions actions) {
        public WalkOn {
            occasions = List.copyOf(occasions);
            roles = List.copyOf(roles);
            actions = actions == null ? Actions.NONE : actions;
        }

        public Optional<Occasion> at(String occasion) {
            return occasions.stream().filter(o -> o.at().equals(occasion)).findFirst();
        }

        public Component displayName() {
            return Component.translatable(name);
        }
    }

    /**
     * 来客自己的动作，都是 PA-Mobs 的名字（标签 {@code kizuna_players_animation_mobs.idle.<名>}、
     * {@code ...gesture.<名>}，剪辑 {@code idle_<名>}、{@code gesture_<名>}，接法见 PA-Mobs 的 npc-poses-cookbook）：
     * {@code fireside} 火边坐的活计（空串用公用的火边坐 {@code campfire}）；{@code idle} 坐着隔一阵随机做的手势；
     * {@code talk} 玩家搭话时轮流做的手势；{@code arrive} 头一回见面走到火边、坐下前站着做的；{@code leave} 玩家走开时
     * 坐着做的；{@code flee} 见势不对起身后做的。空串、空表就是没有。{@code held} 是主手拿的物品 ID（空串空手）。
     * 穿玩家皮肤的来客一律按玩家骨架演（{@code skeleton.player}），坐着搭话不起身（{@code grounded}）。
     */
    public record Actions(String fireside, List<String> idle, List<String> talk, String arrive, String leave,
                          String flee, String held) {
        public static final Actions NONE = new Actions("", List.of(), List.of(), "", "", "", "");

        public Actions {
            idle = List.copyOf(idle);
            talk = List.copyOf(talk);
        }

        /** 全部活计名和手势名（登记方拿去核对剪辑在不在）：活计在前，手势在后。 */
        public List<String> idles() {
            return fireside.isEmpty() ? List.of() : List.of(fireside);
        }

        public List<String> gestures() {
            var all = new ArrayList<String>(idle);
            all.addAll(talk);
            for (String one : List.of(arrive, leave, flee)) {
                if (!one.isEmpty()) {
                    all.add(one);
                }
            }
            return all.stream().distinct().toList();
        }
    }

    /** 剧情认得的场合。 */
    public static Set<String> occasions() {
        return OCCASIONS;
    }

    /**
     * 登记一位来客。校验不过就抛 {@link IllegalArgumentException}（不静默跳过）：ID 空或重复、皮肤没登记、身份不认得、
     * 场合不认得、几率不在 1–100、分组不是从第 1 次起且递增、群演池权重为负、绑定的剧情或角色名空。
     * 同一位重复登记同样的数据无妨（服务端、客户端在同一进程里各调一次）。
     */
    public static void walkOn(WalkOn entry) {
        check(entry.id() != null && !entry.id().isBlank(), "来客 ID 为空");
        check(entry.name() != null && !entry.name().isBlank(), entry.id() + " 没有名字键");
        check(StorySkins.known(entry.skin()), entry.id() + " 的皮肤没登记: " + entry.skin());
        check(SEXES.contains(entry.sex()) && AGES.contains(entry.age()),
                entry.id() + " 的身份不认得: " + entry.sex() + entry.age());
        check(entry.poolWeight() >= 0, entry.id() + " 的群演池权重为负");
        for (var occasion : entry.occasions()) {
            check(OCCASIONS.contains(occasion.at()), entry.id() + " 的场合剧情不认得: " + occasion.at());
            check(occasion.chance() >= 1 && occasion.chance() <= PERCENT, entry.id() + " 的几率要在 1–100");
            check(occasion.restDays() >= 0, entry.id() + " 的间隔天数为负");
            check(occasion.lines() != null && !occasion.lines().isBlank(), entry.id() + " 没有台词前缀");
            check(!occasion.groups().isEmpty() && occasion.groups().getFirst().from() == 1,
                    entry.id() + " 的见面分组要从第 1 次起");
            for (int i = 0; i < occasion.groups().size(); i++) {
                var group = occasion.groups().get(i);
                check(group.talk() >= 1, entry.id() + " 第 " + (i + 1) + " 组没有搭话");
                check(i == 0 || group.from() > occasion.groups().get(i - 1).from(),
                        entry.id() + " 的见面分组要递增");
            }
            if (occasion.gift().isPresent()) {
                var gift = occasion.gift().get();
                check(gift.from() >= 1, entry.id() + " 送东西要从第 1 次见面以后");
                check(registered(gift.item()), entry.id() + " 送的物品没注册: " + gift.item());
                check(gift.gesture().matches("[a-z0-9_]*"), entry.id() + " 的动作名要小写加下划线: " + gift.gesture());
                check(gift.show() >= 0 && gift.show() <= gift.give() && gift.give() <= gift.length(),
                        entry.id() + " 送东西的时刻要先拿出来、再递、再收手: " + gift);
            }
        }
        var actions = entry.actions();
        for (String name : java.util.stream.Stream.concat(actions.idles().stream(), actions.gestures().stream()).toList()) {
            check(name.matches("[a-z0-9_]+"), entry.id() + " 的动作名要小写加下划线: " + name);
        }
        check(actions.held().isEmpty() || registered(actions.held()), entry.id() + " 手里的物品没注册: " + actions.held());
        for (var role : entry.roles()) {
            check(role.story() != null && !role.story().isBlank() && role.role() != null && !role.role().isBlank(),
                    entry.id() + " 绑定的剧情或角色为空");
        }
        var before = WALK_ONS.putIfAbsent(entry.id(), entry);
        check(before == null || before.equals(entry), "来客 " + entry.id() + " 已登记过别的数据");
        for (var role : entry.roles()) {
            var bound = ROLES.putIfAbsent(role.story() + "/" + role.role(), entry.id());
            check(bound == null || bound.equals(entry.id()), role + " 已绑给 " + bound);
        }
    }

    /** 测试用：撤掉一位测试来客和他绑的角色，免得留到别的测试里被抽中。正式登记只增不删。 */
    static void forget(String id) {
        WALK_ONS.remove(id);
        ROLES.values().removeIf(id::equals);
    }

    private static boolean registered(String item) {
        var id = net.minecraft.resources.Identifier.tryParse(item);
        return id != null && net.minecraft.core.registries.BuiltInRegistries.ITEM.containsKey(id);
    }

    private static void check(boolean ok, String message) {
        if (!ok) {
            throw new IllegalArgumentException(message);
        }
    }

    public static Optional<WalkOn> walkOn(String id) {
        return Optional.ofNullable(WALK_ONS.get(id));
    }

    /** 全部来客，按 ID 排，结果只读。 */
    public static List<WalkOn> walkOns() {
        var sorted = new LinkedHashMap<String, WalkOn>();
        WALK_ONS.keySet().stream().sorted().forEach(id -> sorted.put(id, WALK_ONS.get(id)));
        return List.copyOf(sorted.values());
    }

    /** 能在这处场合出场的来客，按 ID 排。 */
    static List<WalkOn> at(String occasion) {
        return walkOns().stream().filter(w -> w.at(occasion).isPresent()).toList();
    }

    /**
     * 叫这位来客到玩家身边这堆点着的篝火来（测试和命令用；平常由「夜里的篝火」抽签叫）。不看时辰、几率和间隔，
     * 照常从暗处走来、坐下、搭话、走开。来客没登记这一场合会抛错；四周没有落脚处返回空。
     */
    public static Optional<Mob> visit(net.minecraft.server.level.ServerPlayer player, net.minecraft.core.BlockPos fire,
                                      String id) {
        var walkOn = walkOn(id).orElseThrow(() -> new IllegalArgumentException("没有这位来客: " + id));
        return NightCampfire.arrive(player, fire, walkOn);
    }

    /** 这位玩家火边眼下的来客。 */
    public static Optional<Mob> visitor(net.minecraft.server.level.ServerPlayer player) {
        return NightCampfire.visitor(player);
    }

    /** 这位玩家见过这位来客几次（坐下打过招呼才算一次）。 */
    public static int seen(net.minecraft.server.level.ServerPlayer player, String id) {
        return NightCampfire.seen(player, id);
    }

    /** 这位玩家收过这位来客送的东西没有（见 {@link Gift}）。 */
    public static boolean gifted(net.minecraft.server.level.ServerPlayer player, String id) {
        return NightCampfire.gifted(player, id);
    }

    /** 这个生物是不是来客，是哪一位。 */
    public static Optional<WalkOn> of(Mob mob) {
        return mob.entityTags().stream().filter(tag -> tag.startsWith(TAG_ID))
                .map(tag -> WALK_ONS.get(tag.substring(TAG_ID.length()))).filter(w -> w != null).findFirst();
    }

    /** 让这个生物成为这位来客：穿他的皮肤、换他的名字、打上标签。 */
    public static void dress(Mob mob, WalkOn walkOn) {
        StorySkins.dress(mob, walkOn.skin());
        mob.setCustomName(walkOn.displayName());
        mob.addTag(TAG_ID + walkOn.id());
    }

    /**
     * 角色绑定：剧情生成演员时调。这个角色绑给了某位来客就换他的皮、名字，返回 true；没绑返回 false，剧情照原样穿。
     */
    public static boolean cast(Mob mob, String story, String role) {
        var id = ROLES.get(story + "/" + role);
        if (id == null) {
            return false;
        }
        dress(mob, WALK_ONS.get(id));
        return true;
    }

    /**
     * 群演：给无名路人穿衣。池里每张自带皮肤算一份，每位来客按群演池权重算几份，一起按 UUID 挑（同一个人一直是同一张）；
     * 挑中来客、且附近没有同一位，就穿他的皮、换他的名字；否则照 {@link StorySkins#dressPasserby} 挑自带的。已穿着的不动。
     */
    public static String dressExtra(Mob mob, String sex, String age) {
        String worn = mob.getAttached(StorySkins.SKIN);
        if (worn != null) {
            return worn;
        }
        var nearby = mob.level().getEntitiesOfClass(Mob.class, mob.getBoundingBox().inflate(StorySkins.CROWD_RADIUS),
                other -> other != mob && other.hasAttached(StorySkins.SKIN));
        var taken = nearby.stream().map(other -> other.getAttached(StorySkins.SKIN)).toList();
        var pick = extra(mob.getUUID(), taken, sex, age);
        if (pick.isPresent()) {
            dress(mob, pick.get());
            return pick.get().skin();
        }
        return StorySkins.dressPasserby(mob, sex, age);
    }

    /** 群演挑不挑来客、挑哪位：只由 UUID、身份和附近已穿的决定，测试直接调。 */
    static Optional<WalkOn> extra(UUID id, Collection<String> taken, String sex, String age) {
        var fits = walkOns().stream().filter(w -> w.poolWeight() > 0 && (sex == null || w.sex().equals(sex))
                && (age == null || w.age().equals(age))).toList();
        if (fits.isEmpty()) {
            return Optional.empty();
        }
        long own = StorySkins.POOL.stream().filter(skin -> (sex == null || StorySkins.sexOf(skin).equals(sex))
                && (age == null || StorySkins.ageOf(skin).equals(age))).count();
        long total = own + fits.stream().mapToLong(WalkOn::poolWeight).sum();
        // 和 StorySkins 挑起点用的不是同一组位，免得「挑中来客」和「挑哪张自带」连在一起。
        long roll = Math.floorMod(Long.rotateLeft(id.getMostSignificantBits(), 17) ^ id.getLeastSignificantBits()
                ^ 0x5DEECE66DL, total);
        if (roll < own) {
            return Optional.empty();
        }
        roll -= own;
        for (var walkOn : fits) {
            if (roll < walkOn.poolWeight()) {
                return taken.contains(walkOn.skin()) ? Optional.empty() : Optional.of(walkOn);
            }
            roll -= walkOn.poolWeight();
        }
        return Optional.empty();
    }
}
