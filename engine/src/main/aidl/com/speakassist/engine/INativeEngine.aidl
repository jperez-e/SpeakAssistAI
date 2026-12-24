package com.speakassist.engine;
import android.os.SharedMemory;
import com.speakassist.engine.IPieces;

/** Réplica de NativeLib: permite que la inferencia viva en el proceso ":engine". */
interface INativeEngine {
    int pid();
    long pssKb();
    /** Carga las bibliotecas nativas. Nada se carga antes de esta llamada. */
    String init();
    void quit();

    long vadLoad(String path);
    void vadReset(long h);
    float vadProcess(long h, in float[] pcm);
    long asrLoad(String path);
    byte[] asrTranscribe(long h, in SharedMemory pcm, int samples, String lang, int threads, int audioCtx, String prompt, int maxTokens);
    long llmLoad(String path, int nCtx, int threads, int batchThreads);
    void llmThreads(long h, int threads, int batchThreads);
    double[] llmGenerate(long h, in String[] segs, in boolean[] trusted, int nPrefix, String grammar, int maxTokens, float temp, int seed, IPieces cb);
    void cancel(long h, boolean v);
    void free(long h);
}
