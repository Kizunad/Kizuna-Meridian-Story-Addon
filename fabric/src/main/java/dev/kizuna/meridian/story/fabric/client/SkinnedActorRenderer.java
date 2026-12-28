package dev.kizuna.meridian.story.fabric.client;

import dev.kizuna.backpack3d.client.WornLayers;
import dev.kizuna.meridian.story.fabric.StorySkins;
import java.util.Optional;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelLayerLocation;
import net.minecraft.client.model.geom.ModelLayers;
import net.minecraft.client.model.geom.builders.CubeDeformation;
import net.minecraft.client.model.geom.builders.LayerDefinition;
import net.minecraft.client.model.player.PlayerModel;
import net.minecraft.client.renderer.entity.ArmorModelSet;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.HumanoidMobRenderer;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.state.HumanoidRenderState;
import net.minecraft.resources.Identifier;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.Mob;

/**
 * 记了专属皮肤的剧情人物：宽臂玩家模型（含外层袖、襟、裤），贴各人的 64×64 皮肤，和陈恪同一套做法。
 * 原版按实体类型挑渲染器，这里由 EntityRenderDispatcher 的两处查找改挑本渲染器（见 mixin），其余生物照旧。
 * 身上的盔甲（剧情人物的固定一套，见 Humanoid {@code BirthOutfits.dressAs}）用原版玩家盔甲层画，PA 照玩家骨架蒙皮。
 */
public final class SkinnedActorRenderer
        extends HumanoidMobRenderer<Mob, SkinnedActorRenderer.State, HumanoidModel<SkinnedActorRenderer.State>> {
    static final ModelLayerLocation LAYER = new ModelLayerLocation(
            Identifier.fromNamespaceAndPath(StorySkins.NAMESPACE, "skinned_actor"), "main");
    private static final float SHADOW_RADIUS = 0.5F;
    private static final int TEXTURE_SIZE = 64;
    private static SkinnedActorRenderer instance;

    /** 渲染状态里带上这一帧要贴的皮肤。 */
    public static final class State extends HumanoidRenderState {
        Identifier skin;
    }

    private SkinnedActorRenderer(EntityRendererProvider.Context context) {
        super(context, new HumanoidModel<>(context.bakeLayer(LAYER)), SHADOW_RADIUS);
        addLayer(new HumanoidArmorLayer<>(this, ArmorModelSet.bake(ModelLayers.PLAYER_ARMOR, context.getModelSet(),
                HumanoidModel::new), context.getEquipmentRenderer()));
        // 背包、挂件和 Gear 的甲（BS3D 的 NpcEquipment 穿上的）。
        addLayer(WornLayers.npc(this));
    }

    static LayerDefinition layer() {
        var mesh = PlayerModel.createMesh(CubeDeformation.NONE, false /* slim */);
        return LayerDefinition.create(mesh, TEXTURE_SIZE, TEXTURE_SIZE);
    }

    /** 原版每次重建渲染器表时跟着重建，拿到的模型层和资源是最新的。 */
    public static void rebuild(EntityRendererProvider.Context context) {
        instance = new SkinnedActorRenderer(context);
    }

    public static SkinnedActorRenderer instance() {
        return instance;
    }

    /** 这个实体该不该用本渲染器：是生物、记了专属皮肤，且渲染器已建好。 */
    public static Optional<SkinnedActorRenderer> forEntity(Entity entity) {
        if (instance == null || !(entity instanceof Mob mob) || !mob.hasAttached(StorySkins.SKIN)) {
            return Optional.empty();
        }
        return Optional.of(instance);
    }

    @Override
    public State createRenderState() {
        return new State();
    }

    @Override
    public void extractRenderState(Mob mob, State state, float partialTick) {
        super.extractRenderState(mob, state, partialTick);
        state.skin = StorySkins.texture(mob.getAttachedOrElse(StorySkins.SKIN, StorySkins.CHARACTERS.getFirst()));
    }

    @Override
    public Identifier getTextureLocation(State state) {
        return state.skin;
    }
}
