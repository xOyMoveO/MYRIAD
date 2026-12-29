package com.myriad.character.skills.huzuo;

import com.myriad.game.duel.DuelClock;
import com.myriad.registry.ModAttributes;
import net.minecraft.network.syncher.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.ai.attributes.*;
import net.minecraft.world.level.Level;

/** A targetable, non-persistent body. No player registration, goals, inventory or reward path. */
public final class ActorEntity extends PathfinderMob {
    private static final EntityDataAccessor<Integer> LOOK=SynchedEntityData.defineId(ActorEntity.class,EntityDataSerializers.INT);
    private static final EntityDataAccessor<Integer> OWNER=SynchedEntityData.defineId(ActorEntity.class,EntityDataSerializers.INT);
    TwinState state;
    boolean paper;
    long root, stun;
    public ActorEntity(EntityType<? extends ActorEntity> type, Level level) {
        super(type,level);
        setNoAi(true);
        setPersistenceRequired();
        setCanPickUpLoot(false);
        setSilent(true);
    }
    public static AttributeSupplier.Builder attributes() {
        return createMobAttributes().add(Attributes.MAX_HEALTH,1000).add(Attributes.FOLLOW_RANGE,48)
                .add(Attributes.MOVEMENT_SPEED,.1).add(ModAttributes.PHYSICAL_DEFENSE)
                .add(ModAttributes.MAGIC_RESISTANCE).add(ModAttributes.TENACITY);
    }
    @Override protected void defineSynchedData(SynchedEntityData.Builder b) {
        super.defineSynchedData(b);
        b.define(LOOK,0);
        b.define(OWNER,0);
    }
    void look(boolean wei,boolean disguise,boolean walking,boolean swing) {
        entityData.set(OWNER,state.p.getId());
        entityData.set(LOOK,(wei?1:0)|(paper?2:0)|(disguise?4:0)|(walking?8:0)|(swing?16:0));
    }
    public int look() { return entityData.get(LOOK); }
    public int ownerId() { return entityData.get(OWNER); }
    public boolean paper() { return paper; }
    @Override public void tick() {
        if (!level().isClientSide() && (state==null || TwinState.ACTIVE.get(state.p.getUUID())!=state)) {
            discard();
            return;
        }
        super.tick();
    }
    public void control(int ticks,boolean hard) {
        long until=DuelClock.now(this)+ticks;
        if (hard) stun=Math.max(stun,until); else root=Math.max(root,until);
    }
    boolean controlled() { return Math.max(stun,root)>DuelClock.now(this); }
    @Override public boolean isPushable() { return false; }
    @Override public void push(Entity e) {}
    @Override public boolean removeWhenFarAway(double distance) { return false; }
}
