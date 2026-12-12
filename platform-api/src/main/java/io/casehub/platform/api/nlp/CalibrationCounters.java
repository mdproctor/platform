package io.casehub.platform.api.nlp;

public record CalibrationCounters(long autoCorrect, long autoIncorrect,
                                   long confirmCorrect, long confirmIncorrect) {

    public static CalibrationCounters empty() {
        return new CalibrationCounters(0, 0, 0, 0);
    }

    public long autoTotal() { return autoCorrect + autoIncorrect; }

    public long confirmTotal() { return confirmCorrect + confirmIncorrect; }
}
