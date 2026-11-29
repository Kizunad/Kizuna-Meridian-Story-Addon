package dev.kizuna.meridian.story.fabric;

import com.mojang.serialization.Codec;
import java.util.List;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentSyncPredicate;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Mob;

/**
 * 重要剧情人物的专属皮肤：按人物 ID 记在实体上，存档、并同步给客户端。客户端见到记了皮肤的生物，就换成玩家同款的人形模型
 * 贴这张 64×64 皮肤，PA 也改用玩家骨架播动作。实体本身照旧是村民、流浪商人或卫道士，AI 和生人逻辑不变；没记的照旧。
 */
public final class StorySkins {
    public static final String NAMESPACE = "meridian_story";
    /** 渡口旧案第一批八人；人物 ID 和 WuxiaRules.Contact 的键一致。 */
    public static final List<String> CHARACTERS = List.of("he_dengcao", "ye_tingjiang", "guan_bosheng",
            "jiang_zhaoyan", "fei_tingchao", "pu_shouyan", "ferry_clerk", "baiwei_master");
    public static final AttachmentType<String> SKIN = AttachmentRegistry.create(
            Identifier.fromNamespaceAndPath(NAMESPACE, "skin"), builder -> builder.persistent(Codec.STRING)
                    .syncWith(ByteBufCodecs.STRING_UTF8, AttachmentSyncPredicate.all()));

    private StorySkins() {
        // 只有静态方法。
    }

    /** 模组初始化时调一次，让附件类型在注册表冻结前登记。 */
    static void register() {
        if (SKIN == null) {
            throw new IllegalStateException("剧情皮肤附件没有登记");
        }
    }

    /** 给剧情人物穿上专属皮肤；同一张已经穿着就不再写，免得每次都触发同步。 */
    public static void dress(Mob mob, String character) {
        if (!CHARACTERS.contains(character)) {
            throw new IllegalArgumentException("没有这个人物的皮肤: " + character);
        }
        if (!character.equals(mob.getAttached(SKIN))) {
            mob.setAttached(SKIN, character);
        }
    }

    public static Identifier texture(String character) {
        return Identifier.fromNamespaceAndPath(NAMESPACE, "textures/entity/npc/" + character + ".png");
    }
}
