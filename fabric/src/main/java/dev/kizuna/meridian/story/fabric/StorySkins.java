package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import dev.kizuna.meridian.humanoid.fabric.BirthOutfits;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;

/**
 * 重要剧情人物的专属皮肤：按人物 ID 记在实体上，存档、并同步给客户端。客户端见到记了皮肤的生物，就换成玩家同款的人形模型
 * 贴这张 64×64 皮肤，PA 也改用玩家骨架播动作。实体本身照旧是村民、流浪商人或卫道士，AI 和生人逻辑不变；没记的照旧。
 */
public final class StorySkins {
    public static final String NAMESPACE = "meridian_story";
    /** 渡口旧案第一批八人；人物 ID 和 WuxiaRules.Contact 的键一致。 */
    public static final List<String> FERRY_CASE = List.of("he_dengcao", "ye_tingjiang", "guan_bosheng",
            "jiang_zhaoyan", "fei_tingchao", "pu_shouyan", "ferry_clerk", "baiwei_master");
    /** 第二批以后：有名有姓、有台词的剧情演员，人物志里各有条目，各一张，不走群演池。 */
    public static final List<String> CAST = List.of("road_footman", "blind_seer", "escort_guard", "escort_chief",
            "bandit_chief", "bandit", "temple_cultist", "fallen_cultivator", "frantic_cultivator", "herb_gatherer",
            "cave_elder", "inn_keeper", "avenger_youth", "friend_zhou", "young_escort",
            // 劫镖同一场：四个镖师、六个喽啰每人一张（脸、头巾帽、衣色各不相同）
            "escort_guard_2", "escort_guard_3", "escort_guard_4", "bandit_2", "bandit_3", "bandit_4", "bandit_5",
            "bandit_6",
            // 子夜鬼市、药崖、事件 2/3/5、传功、劫镖失主、荒路客栈
            "ghost_herbwife", "ghost_bookseller", "ghost_oddsman", "seal_receiver", "book_hawker", "herb_buyer",
            "frantic_disciple", "village_disciple", "cart_owner", "inn_traveler", "inn_guest",
            // 村外擂七个角色
            "ring_patron", "ring_house", "ring_bettor", "ring_white", "ring_second", "ring_third", "ring_master",
            // 名声旺了找上门的三位访客，和来讨说法的苦主
            "fame_challenger", "fame_admirer", "fame_bounty_hunter", "fame_aggrieved",
            // 白苇馆来问话的执事
            "baiwei_steward",
            // 占着地方的两位：山寨大头目、寒玉洞练功的人
            "fort_chief", "ice_sitter",
            // 清江渡踏水过江的老人
            "river_elder");
    /** 各门各派的人物：分档的一档一张，有名有姓的一人一张。只画了第一层，外层留给行头。 */
    public static final List<String> SECTS = List.of(
            // 各派分档：弟子、长老、掌门，教众到教主，别派，联军，白棚大夫
            "shaolin_disciple", "shaolin_elder", "shaolin_abbot", "wudang_disciple", "wudang_elder",
            "wudang_master", "emei_disciple", "emei_elder", "emei_master", "kunlun_disciple", "kunlun_elder",
            "kunlun_master", "mojiao_acolyte", "mojiao_altar_master", "mojiao_left_guardian",
            "mojiao_right_guardian", "mojiao_lord", "duzhai_member", "duzhai_chief", "firetemple_monk",
            "firetemple_priest", "ganshi_walker", "ganshi_master", "ganshi_corpse", "alliance_soldier",
            "alliance_bearer", "alliance_messenger", "alliance_wounded", "truce_healer",
            // 长明教，加平头山守墓人、崖脚卖茶的
            "mojiao_lord_plain", "mojiao_cen_po", "mojiao_yan_wugui", "mojiao_zhan_wen", "mojiao_ji_youyu",
            "mojiao_song_chi", "mojiao_a_zhu", "mojiao_niu_dashao", "mojiao_lao_keng", "mojiao_liu_zhezhi",
            "pingtou_shi_jiu", "yakou_wan_sao",
            // 瓮寨、烬寺、归乡门
            "duzhai_lan_sanniang", "duzhai_a_luo", "duzhai_xiao_weng", "duzhai_lan_laoer", "firetemple_a_da",
            "firetemple_hu_liu", "ganshi_liao_jiuniang", "ganshi_xia_bo",
            // 少林
            "shaolin_kuan_gu", "shaolin_kuan_mo", "shaolin_hui_an", "shaolin_ming_yan", "shaolin_ming_dun",
            "shaolin_ming_dou", "shaolin_wei_si",
            // 武当
            "wudang_zhu_huaiyuan", "wudang_cheng_yanqiu", "wudang_wen_di", "wudang_shen_shushi", "wudang_han_shi",
            "wudang_shang_ruogu", "wudang_luo_xiaoman", "wudang_chu_wei", "wudang_lao_qiao",
            // 峨眉
            "emei_jing_heng", "emei_jing_wujiu", "emei_su_ling", "emei_ye_qingyuan", "emei_xiao_xing",
            "emei_ding_yiwei", "emei_wen_bo",
            // 昆仑
            "kunlun_yan_tongchen", "kunlun_gu_jiuling", "kunlun_alimu", "kunlun_xue_guandou", "kunlun_lu_binghe",
            "kunlun_xie_changfeng", "kunlun_qi_xiaohan",
            // 樟荫谷、丐帮、铁背门
            "zhangyin_shao_ping", "zhangyin_pei_cheng", "zhangyin_jiang_po", "zhangyin_bai_zhu",
            "zhangyin_changgeng", "zhangyin_du_ruo", "gaibang_she_jiu", "gaibang_ya_sao", "gaibang_que_li",
            "gaibang_he_banxian", "gaibang_tie_dan", "gaibang_jiuyi", "tiebei_hao_zhong", "tiebei_qiu_daniang",
            "tiebei_he_men", "tiebei_hao_shu", "tiebei_xiao_doubao", "tiebei_jiu_qi",
            // 断石山庄、半月书院
            "duanshi_shen_duanlou", "duanshi_yin_suge", "duanshi_gao_bo", "duanshi_zhuo_yifan",
            "duanshi_yu_niangzi", "duanshi_a_song", "banyue_ji_changgeng", "banyue_yang_jie", "banyue_he_caiwei",
            "banyue_meng_xiaokai", "banyue_wan_sansheng", "banyue_xiao_haozi",
            // 垄上门、覆舟帮、闻家石堡
            "longshang_mao_qiniang", "longshang_ge_sandao", "longshang_tian_xiaosui", "longshang_a_hua",
            "longshang_erwa_niang", "longshang_lao_xia", "fuzhou_man_sanjiang", "fuzhou_you_suanpan",
            "fuzhou_luo_tiaoyu", "fuzhou_lao_dingzi", "fuzhou_shuiwa_nai", "fuzhou_lu_si", "wenjia_wen_buming",
            "wenjia_wen_xian", "wenjia_wen_dachui", "wenjia_qiqiao_po", "wenjia_wen_dou", "wenjia_yu_mao");
    /** 城镇商人三位掌柜（商人附属的店铺人物穿：{@code StorySkins.dress(mob, "apothecary_keeper")}）。 */
    public static final List<String> TOWN_MERCHANTS = List.of("apothecary_keeper", "smith_keeper", "bookshop_master");
    /** 群演池：给没有人物条目的无名路人。每张带性别和年纪，{@link #dressPasserby} 按调用方要的身份挑。 */
    public static final List<String> POOL = List.of("traveling_merchant", "fisherman", "woodcutter", "scholar",
            "wandering_taoist", "street_performer", "blacksmith", "village_woman", "market_aunt", "old_woman",
            "old_farmer", "hunter", "ferryman", "tea_seller");
    /** 池里每张的 {性别, 年纪}：男/女，少/壮/老。 */
    private static final java.util.Map<String, String[]> POOL_TAGS = java.util.Map.ofEntries(
            java.util.Map.entry("traveling_merchant", new String[]{"男", "壮"}),
            java.util.Map.entry("fisherman", new String[]{"男", "老"}),
            java.util.Map.entry("woodcutter", new String[]{"男", "壮"}),
            java.util.Map.entry("scholar", new String[]{"男", "少"}),
            java.util.Map.entry("wandering_taoist", new String[]{"男", "壮"}),
            java.util.Map.entry("street_performer", new String[]{"女", "少"}),
            java.util.Map.entry("blacksmith", new String[]{"男", "壮"}),
            java.util.Map.entry("village_woman", new String[]{"女", "壮"}),
            java.util.Map.entry("market_aunt", new String[]{"女", "壮"}),
            java.util.Map.entry("old_woman", new String[]{"女", "老"}),
            java.util.Map.entry("old_farmer", new String[]{"男", "老"}),
            java.util.Map.entry("hunter", new String[]{"男", "壮"}),
            java.util.Map.entry("ferryman", new String[]{"男", "壮"}),
            java.util.Map.entry("tea_seller", new String[]{"男", "老"}));
    public static final List<String> CHARACTERS = concat(FERRY_CASE, CAST, TOWN_MERCHANTS, SECTS, POOL);
    /** 别的附属登记的皮肤：人物 ID → 贴图；服务端和客户端两边都要在模组初始化时登记（见 {@link #register}）。 */
    private static final java.util.Map<String, Identifier> REGISTERED = new java.util.concurrent.ConcurrentHashMap<>();
    /** 挑群演皮肤时看这么远之内别人穿的什么，同一处不撞脸。 */
    static final double CROWD_RADIUS = 24;
    public static final AttachmentType<String> SKIN = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath(NAMESPACE, "skin"), builder -> builder.persistent(Codec.STRING)
                    .syncWith(ByteBufCodecs.STRING_UTF8, AttachmentSyncPredicate.all()));

    /** PA-Mobs 的「换了玩家骨架」标签：穿专属皮肤的村民、流浪商人按玩家几何画，必须播不带 _robed 的玩家版剪辑。 */
    public static final String PLAYER_SKELETON_TAG = "kizuna_players_animation_mobs.skeleton.player";

    private StorySkins() {
        // 只有静态方法。
    }

    /** 模组初始化时调一次，让附件类型在注册表冻结前登记。 */
    static void register() {
        if (SKIN == null) {
            throw new IllegalStateException("剧情皮肤附件没有登记");
        }
    }

    /**
     * 公共入口：别的附属登记自己的人物皮肤。{@code id} 建议带自己的命名空间前缀（如 {@code "merchants:grocer"}），
     * {@code texture} 是 64×64 宽臂玩家皮肤（含外层）。登记后用 {@link #dress} 穿，存档和客户端同步和 Story 自带的一样。
     * 两边（服务端和客户端）都要在初始化时登记同一个 ID；同一 ID 重复登记同一张贴图无妨，换成别的贴图或撞上 Story 自带的 ID 会抛错。
     */
    public static void register(String id, Identifier texture) {
        if (id == null || id.isBlank() || texture == null) {
            throw new IllegalArgumentException("皮肤 ID 和贴图都要给");
        }
        if (CHARACTERS.contains(id)) {
            throw new IllegalArgumentException("和 Story 自带人物重名: " + id);
        }
        var before = REGISTERED.putIfAbsent(id, texture);
        if (before != null && !before.equals(texture)) {
            throw new IllegalArgumentException("人物 " + id + " 已登记别的贴图: " + before);
        }
    }

    /** 这个人物 ID 有没有皮肤（自带的或别的附属登记的）。 */
    public static boolean known(String id) {
        return CHARACTERS.contains(id) || REGISTERED.containsKey(id);
    }

    /** 剧情人物固定一套盔甲的身份 ID：Humanoid 身份表里的 {@code story_<人物键>}，见 {@link #dress}。 */
    public static final String OUTFIT_PREFIX = "story_";

    /**
     * 给剧情人物穿上专属皮肤；同一张已经穿着就不再写，免得每次都触发同步。人物在身份表里配了固定一套盔甲
     * （{@code data/meridian_story/meridian_humanoid/outfit/story_<人物键>.json}）的，同时照它穿上：只往空槽穿，
     * 同一实体只穿一次，打死后重新到场的新实体再穿（{@link BirthOutfits#dressAs}）。没配的不穿。
     */
    public static void dress(Mob mob, String character) {
        if (!known(character)) {
            throw new IllegalArgumentException("没有这个人物的皮肤: " + character);
        }
        if (!character.equals(mob.getAttached(SKIN))) {
            mob.setAttached(SKIN, character);
        }
        mob.addTag(PLAYER_SKELETON_TAG);
        BirthOutfits.dressAs(mob, outfit(character));
    }

    /** 人物键对应的盔甲身份 ID；别的附属登记的带命名空间的键，冒号换成下划线。 */
    static String outfit(String character) {
        return OUTFIT_PREFIX + character.replace(':', '_');
    }

    /** 脱下专属皮肤，同时摘掉玩家骨架标签，村民回到袍子版剪辑。 */
    public static void undress(Mob mob) {
        mob.removeAttached(SKIN);
        mob.removeTag(PLAYER_SKELETON_TAG);
    }

    /** 池里这张的性别（男/女）。 */
    public static String sexOf(String skin) {
        return POOL_TAGS.get(skin)[0];
    }

    /** 有名有姓的人物里的女子；剧情文字里都写作「她」。 */
    private static final java.util.Set<String> CAST_WOMEN =
            java.util.Set.of("ye_tingjiang", "jiang_zhaoyan", "ghost_herbwife",
                    // 各门各派，按人物设定；设定没写明男女的（祁小寒、阿滑、闻豆、小瓮）不列
                    "emei_disciple", "emei_elder", "emei_master", "emei_jing_heng", "emei_su_ling",
                    "emei_ye_qingyuan", "emei_xiao_xing", "wudang_cheng_yanqiu", "wudang_luo_xiaoman",
                    "kunlun_master", "kunlun_alimu", "mojiao_left_guardian", "mojiao_cen_po", "mojiao_a_zhu",
                    "yakou_wan_sao", "duzhai_lan_sanniang", "firetemple_a_da", "ganshi_liao_jiuniang",
                    "zhangyin_jiang_po", "zhangyin_bai_zhu", "zhangyin_du_ruo", "gaibang_ya_sao",
                    "tiebei_qiu_daniang", "tiebei_xiao_doubao", "duanshi_yin_suge", "duanshi_yu_niangzi",
                    "banyue_he_caiwei", "banyue_meng_xiaokai", "longshang_mao_qiniang",
                    "longshang_tian_xiaosui", "longshang_erwa_niang", "fuzhou_man_sanjiang", "fuzhou_shuiwa_nai",
                    "fuzhou_lu_si", "wenjia_wen_xian", "wenjia_qiqiao_po");

    /** 这个人是不是女子：看他穿的哪张皮肤，来客看登记的身份；没穿专属皮肤的认不出，算不是。 */
    public static boolean woman(LivingEntity entity) {
        String skin = entity.getAttached(SKIN);
        if (skin == null) {
            return false;
        }
        if (POOL_TAGS.containsKey(skin)) {
            return sexOf(skin).equals("女");
        }
        return CAST_WOMEN.contains(skin) || StoryCast.walkOns().stream()
                .anyMatch(guest -> guest.skin().equals(skin) && guest.sex().equals("女"));
    }

    /** 池里这张的年纪（少/壮/老）。 */
    public static String ageOf(String skin) {
        return POOL_TAGS.get(skin)[1];
    }

    /** 无名路人，不限身份：见 {@link #dressPasserby(Mob, String, String)}。 */
    public static String dressPasserby(Mob mob) {
        return dressPasserby(mob, null, null);
    }

    /**
     * 无名路人（人物志里没有条目的人）：已经穿着就不动（同一个人一直是同一张，存档里也记着）；没穿就从 {@link #POOL}
     * 里按身份挑：{@code sex} 是 男/女、{@code age} 是 少/壮/老，给 null 就不限。起点按实体 UUID 在符合身份的几张里定，
     * 依次往后找第一张附近 {@link #CROWD_RADIUS} 格内没人穿的；符合的都有人穿了，就用起点那张。
     */
    public static String dressPasserby(Mob mob, String sex, String age) {
        String worn = mob.getAttached(SKIN);
        if (worn != null) {
            mob.addTag(PLAYER_SKELETON_TAG);
            return worn;
        }
        var nearby = mob.level().getEntitiesOfClass(Mob.class, mob.getBoundingBox().inflate(CROWD_RADIUS),
                other -> other != mob && other.hasAttached(SKIN));
        var taken = nearby.stream().map(other -> other.getAttached(SKIN)).toList();
        String pick = passerby(mob.getUUID(), taken, sex, age);
        mob.setAttached(SKIN, pick);
        mob.addTag(PLAYER_SKELETON_TAG);
        return pick;
    }

    /** 群演挑哪张：只由 UUID、身份和附近已穿的决定，测试直接调。 */
    static String passerby(java.util.UUID id, java.util.Collection<String> taken) {
        return passerby(id, taken, null, null);
    }

    static String passerby(java.util.UUID id, java.util.Collection<String> taken, String sex, String age) {
        var fits = POOL.stream().filter(skin -> (sex == null || sexOf(skin).equals(sex))
                && (age == null || ageOf(skin).equals(age))).toList();
        if (fits.isEmpty()) {
            throw new IllegalArgumentException("池里没有这个身份的人: " + sex + age);
        }
        int start = Math.floorMod(id.getLeastSignificantBits() ^ id.getMostSignificantBits(), fits.size());
        for (int i = 0; i < fits.size(); i++) {
            String skin = fits.get((start + i) % fits.size());
            if (!taken.contains(skin)) {
                return skin;
            }
        }
        return fits.get(start);
    }

    @SafeVarargs
    private static List<String> concat(List<String>... lists) {
        var all = new ArrayList<String>();
        for (var list : lists) {
            all.addAll(list);
        }
        return List.copyOf(all);
    }

    public static Identifier texture(String character) {
        var registered = REGISTERED.get(character);
        if (registered != null) {
            return registered;
        }
        return Identifier.fromNamespaceAndPath(NAMESPACE, "textures/entity/npc/" + character + ".png");
    }
}
