#include <jni.h>
#include <stdint.h>
#include "lame/lame.h"

JNIEXPORT jlong JNICALL Java_pe_grabalo_app_EscritorMp3_nuevo(JNIEnv *e, jclass c, jint hz, jint kbps) {
    lame_t g = lame_init();
    if (!g) return 0;
    lame_set_in_samplerate(g, hz);
    lame_set_out_samplerate(g, hz > 48000 ? 48000 : hz);
    lame_set_num_channels(g, 2);
    lame_set_mode(g, JOINT_STEREO);
    lame_set_VBR(g, vbr_off);
    lame_set_brate(g, kbps);
    lame_set_quality(g, 2);
    lame_set_bWriteVbrTag(g, 0);
    if (kbps >= 256) lame_set_lowpassfreq(g, 20000);
    if (lame_init_params(g) < 0) { lame_close(g); return 0; }
    return (jlong) (intptr_t) g;
}

/* pcm: estéreo intercalado, de -1 a 1 */
JNIEXPORT jint JNICALL Java_pe_grabalo_app_EscritorMp3_codificar(JNIEnv *e, jclass c, jlong h, jfloatArray pcm, jint cuadros, jbyteArray sal) {
    jsize cabe = (*e)->GetArrayLength(e, sal);
    jfloat *p = (*e)->GetFloatArrayElements(e, pcm, 0);
    jbyte *s = (*e)->GetByteArrayElements(e, sal, 0);
    int n = lame_encode_buffer_interleaved_ieee_float((lame_t) (intptr_t) h, p, cuadros, (unsigned char *) s, cabe);
    (*e)->ReleaseByteArrayElements(e, sal, s, 0);
    (*e)->ReleaseFloatArrayElements(e, pcm, p, JNI_ABORT);
    return n;
}

JNIEXPORT jint JNICALL Java_pe_grabalo_app_EscritorMp3_terminar(JNIEnv *e, jclass c, jlong h, jbyteArray sal) {
    jsize cabe = (*e)->GetArrayLength(e, sal);
    jbyte *s = (*e)->GetByteArrayElements(e, sal, 0);
    int n = lame_encode_flush((lame_t) (intptr_t) h, (unsigned char *) s, cabe);
    (*e)->ReleaseByteArrayElements(e, sal, s, 0);
    lame_close((lame_t) (intptr_t) h);
    return n;
}
