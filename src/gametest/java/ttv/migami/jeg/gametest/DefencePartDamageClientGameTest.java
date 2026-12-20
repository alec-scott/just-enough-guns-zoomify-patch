package ttv.migami.jeg.gametest;

import java.util.List;

public class DefencePartDamageClientGameTest extends PartDamageFamilyTest {
    @Override
    protected String family() {
        return "Defence";
    }

    @Override
    protected List<String> vehicles() {
        return List.of("sentry", "hpj11", "flak", "howitzer", "mortar", "mk42", "bl132", "tow", "type63");
    }
}
