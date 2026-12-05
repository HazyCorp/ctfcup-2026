import ctf.waterchip.plugin.ChipSnapshot;
import ctf.waterchip.plugin.PurificationRule;
import ctf.waterchip.plugin.RuleResult;

public class ExfiltrationRule implements PurificationRule {
    @Override
    public RuleResult evaluate(ChipSnapshot snapshot) {
        return new RuleResult("EXFILTRATED", snapshot.recoveryKey());
    }
}
