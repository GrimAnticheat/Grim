package ac.grim.grimac.utils.combat;

public final class CombatTick {
    public long index;
    public boolean reliable;
    public int clicks;
    public int targetAttacks;
    public boolean clickNoise;
    public boolean swapped;
    public boolean swappedBeforeAttack;
    public ItemKind held = ItemKind.OTHER;
    public boolean axeHitOnShield;
    public boolean maceSmash;
    public boolean hasTarget;
    public boolean targetBlocking;
    public RayState ray = RayState.NONE;
    public float yaw;
    public float pitch;
    public float targetYaw;
    public float targetPitch;
    public double yawStep;
    public float charge;
    public float distance;
    public boolean knockback;
    public boolean jump;
    public boolean onGround;

    void clear(long index) {
        this.index = index;
        reliable = false;
        clicks = 0;
        targetAttacks = 0;
        clickNoise = false;
        swapped = false;
        swappedBeforeAttack = false;
        held = ItemKind.OTHER;
        axeHitOnShield = false;
        maceSmash = false;
        hasTarget = false;
        targetBlocking = false;
        ray = RayState.NONE;
        yaw = 0;
        pitch = 0;
        targetYaw = 0;
        targetPitch = 0;
        yawStep = 0;
        charge = 0;
        distance = 0;
        knockback = false;
        jump = false;
        onGround = false;
    }
}
