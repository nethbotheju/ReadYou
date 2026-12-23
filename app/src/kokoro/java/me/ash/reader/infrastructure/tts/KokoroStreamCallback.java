package me.ash.reader.infrastructure.tts;

import kotlin.jvm.functions.Function1;

/**
 * sherpa-onnx 1.12.26's JNI callback lookup expects a method with the exact JVM signature
 * {@code invoke([F)Ljava/lang/Integer;}. Kotlin 2.x compiles lambdas with invokedynamic, so pass
 * this Java implementation instead.
 */
public final class KokoroStreamCallback implements Function1<float[], Integer> {
    public interface Handler {
        boolean onSamples(float[] samples);
    }

    private final Handler handler;

    public KokoroStreamCallback(Handler handler) {
        this.handler = handler;
    }

    @Override
    public Integer invoke(float[] samples) {
        return handler.onSamples(samples) ? 1 : 0;
    }
}
