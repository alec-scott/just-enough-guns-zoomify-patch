package ttv.migami.jeg.gametest;

import java.util.List;

public class FixedWingPartDamageClientGameTest extends PartDamageFamilyTest {
    @Override
    protected String family() {
        return "FixedWing";
    }

    @Override
    protected List<String> vehicles() {
        return List.of("ac130", "tom6");
    }
}
