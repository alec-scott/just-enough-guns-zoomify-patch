package ttv.migami.jeg.gametest;

import java.util.List;

public class WheeledPartDamageClientGameTest extends PartDamageFamilyTest {
    @Override
    protected String family() {
        return "Wheeled";
    }

    @Override
    protected List<String> vehicles() {
        return List.of("pickup", "pickup_hmg", "pickup_rocket", "pickup_tow", "lav150", "lav25", "lavad", "truck");
    }
}
