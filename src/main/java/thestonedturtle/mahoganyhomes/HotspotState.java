package thestonedturtle.mahoganyhomes;

import lombok.Getter;

@Getter
public enum HotspotState
{
    DEFAULT(0),
    NEEDS_REPAIR(1),
    REPAIRED(2),
    REMOVE(3),
    BUILD(4),
    BUILT_TIER_1(5),
    BUILT_TIER_2(6),
    BUILT_TIER_3(7),
    BUILT_TIER_4(8);

    private final int value;

    HotspotState(int i)
    {
        value = i;
    }

}
