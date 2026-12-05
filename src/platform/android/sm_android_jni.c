/* JNI entry points for the Android app's Java side (android/app/src/main/java/
 * com/snesrecomp/supermetroid). Only glue: each call forwards to the
 * framework's Android host API (snesrecomp runner/src/desktop/android_host.h),
 * which hands the request to the emulation thread. */
#include <jni.h>
#include <stdint.h>
#include "android_host.h"

/* TouchControlsView: the on-screen pad, as a SNES pad word (B=bit 0 ... R=bit
 * 11, the host's g_pad_buttons layout). The host ORs it with keyboard and
 * controller input every frame. */
JNIEXPORT void JNICALL
Java_com_snesrecomp_supermetroid_TouchControlsView_nativeSetButtons(JNIEnv *env, jclass cls,
                                                                     jint buttons) {
  (void)env;
  (void)cls;
  snesrecomp_android_input((uint32_t)buttons);
}
