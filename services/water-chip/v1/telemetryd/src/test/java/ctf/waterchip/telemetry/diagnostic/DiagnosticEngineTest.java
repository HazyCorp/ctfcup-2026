package ctf.waterchip.telemetry.diagnostic;

import ctf.waterchip.telemetry.api.DiagnoseRequest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DiagnosticEngineTest {

    private final DiagnosticEngine engine = new DiagnosticEngine();

    private DiagnoseRequest.ChipSnapshot chip(String mode) {
        return new DiagnoseRequest.ChipSnapshot(1042L, "WC-001042", "AQUAPUR_13", "Vault 13",
                mode, "FW-AQUA-2.0", "FLAG{secret-material}");
    }

    private DiagnoseRequest.Sample sample(double ph, double turbidity, double radiation, double temperature) {
        return new DiagnoseRequest.Sample(ph, turbidity, radiation, temperature);
    }

    @Test
    void contaminatedSampleMatchesReferenceCalculation() {
        DiagnosticResult r = engine.diagnose(chip("REVERSE_OSMOSIS"), sample(7.12, 8.4, 0.04, 18.2));
        assertEquals(52, r.qualityIndex());
        assertEquals(69, r.filterWearPercent());
        assertEquals("CONTAMINATED", r.status());
        assertEquals("MEDIUM", r.failureRisk());
        assertEquals("REVERSE_OSMOSIS", r.recommendedMode());
    }

    @Test
    void cleanWaterIsNormalAndKeepsCurrentMode() {
        DiagnosticResult r = engine.diagnose(chip("CHARCOAL"), sample(7.0, 0.5, 0.01, 20.0));
        assertEquals(97, r.qualityIndex());
        assertEquals("NORMAL", r.status());
        assertEquals("LOW", r.failureRisk());
        assertEquals("CHARCOAL", r.recommendedMode());
        assertEquals(5, r.filterWearPercent());
    }

    @Test
    void qualityBoundaryOf75IsNormal() {
        DiagnosticResult r = engine.diagnose(chip("UV"), sample(7.0, 1.0, 0.2, 20.0));
        assertEquals(75, r.qualityIndex());
        assertEquals("NORMAL", r.status());
        assertEquals("HIGH", r.failureRisk());
        assertEquals("MULTI_STAGE", r.recommendedMode());
    }

    @Test
    void criticalSampleIsClampedToZero() {
        DiagnosticResult r = engine.diagnose(chip("CHARCOAL"), sample(2.0, 20.0, 0.5, 40.0));
        assertEquals(0, r.qualityIndex());
        assertEquals("CRITICAL", r.status());
        assertEquals("HIGH", r.failureRisk());
        assertEquals(100, r.filterWearPercent());
        assertEquals("MULTI_STAGE", r.recommendedMode());
    }

    @Test
    void radiationThresholdIsStrict() {
        DiagnosticResult r = engine.diagnose(chip("MULTI_STAGE"), sample(7.0, 1.0, 0.05, 20.0));
        assertEquals("NORMAL", r.status());
        assertEquals("LOW", r.failureRisk());
        assertEquals("MULTI_STAGE", r.recommendedMode());
    }

    @Test
    void temperaturePenaltyStartsAboveThirty() {
        DiagnosticResult at30 = engine.diagnose(chip("UV"), sample(7.0, 1.0, 0.01, 30.0));
        DiagnosticResult at31 = engine.diagnose(chip("UV"), sample(7.0, 1.0, 0.01, 31.0));
        assertEquals(94, at30.qualityIndex());
        assertEquals(92, at31.qualityIndex());
    }

    @Test
    void phDeviationLowersQualityAndIsReported() {
        DiagnosticResult r = engine.diagnose(chip("UV"), sample(5.5, 1.0, 0.01, 20.0));
        assertEquals(72, r.qualityIndex());
        assertEquals("CONTAMINATED", r.status());
        assertTrue(r.diagnostic().contains("pH"));
    }

    @Test
    void diagnosticMessageNeverLeaksRecoveryKey() {
        DiagnosticResult r = engine.diagnose(chip("CHARCOAL"), sample(1.0, 99.0, 9.9, 99.0));
        assertFalse(r.diagnostic().contains("FLAG{secret-material}"));
        assertFalse(r.diagnostic().contains("WC-001042"));
        assertTrue(r.diagnostic().length() <= 512);
    }
}
