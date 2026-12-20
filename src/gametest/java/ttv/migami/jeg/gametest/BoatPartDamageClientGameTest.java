package ttv.migami.jeg.gametest;

import java.util.List;

public class BoatPartDamageClientGameTest extends PartDamageFamilyTest {
    @Override
    protected String family() {
        return "Boat";
    }

    @Override
    protected List<String> vehicles() {
        return List.of("speedboat");
    }
}
