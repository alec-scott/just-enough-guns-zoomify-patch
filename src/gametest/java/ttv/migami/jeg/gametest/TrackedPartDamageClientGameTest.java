package ttv.migami.jeg.gametest;

import java.util.List;

public class TrackedPartDamageClientGameTest extends PartDamageFamilyTest {
    @Override
    protected String family() {
        return "Tracked";
    }

    @Override
    protected List<String> vehicles() {
        return List.of("bmp2", "plz05", "yx100", "bulldozer");
    }
}
