package ttv.migami.jeg.gametest;

import java.util.List;

public class RotorcraftPartDamageClientGameTest extends PartDamageFamilyTest {
    @Override
    protected String family() {
        return "Rotorcraft";
    }

    @Override
    protected List<String> vehicles() {
        return List.of("mi28", "ch47");
    }
}
