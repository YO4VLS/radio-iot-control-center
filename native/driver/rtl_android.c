/* SPDX-License-Identifier: GPL-3.0-or-later
 * Radio & IoT Android USB adapter; Android owns the granted USB device descriptor.
 * Original integration, not an OEM binary. Never writes EEPROM, transmits RF or enables bias tee.
 */
#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include <unistd.h>
#include <stdio.h>
#include <string.h>
#include <errno.h>
#include "rtl-sdr.h"
#include "libusb.h"

int rtlsdr_open_fd(rtlsdr_dev_t **out_dev, int fd);
int rtlsdr_read_sync_timeout(rtlsdr_dev_t *dev, void *buf, int len, int *n_read, unsigned timeout_ms);
typedef struct {
    rtlsdr_dev_t *dev;
    int fd;
    unsigned char buffer[131072];
} receiver;

static void error(JNIEnv *env, const char *stage, int code){
    char msg[180];snprintf(msg,sizeof(msg),"RTL-SDR %s: %d",stage,code);
    jclass cls=(*env)->FindClass(env,"java/io/IOException");
    if(cls) (*env)->ThrowNew(env,cls,msg);
}
static void release(receiver *r){
    if (!r) return;
    if(r->dev){rtlsdr_set_bias_tee(r->dev,0);rtlsdr_close(r->dev);}
    if(r->fd>=0)close(r->fd);
    free(r);
}
JNIEXPORT jlong JNICALL Java_ro_radioiot_control_RtlNativeRx_nativeOpen(JNIEnv *env,jobject thiz,jint fd,jlong hz,jint rate,jint gain,jint ppm,jint direct){
    (void)thiz;
    if (fd<0||hz<500000||hz>1766000000LL||rate<225001||rate>3200000||ppm< -200||ppm>200||direct<0||direct>2){error(env,"config",EINVAL);return 0;}
    receiver *r=calloc(1,sizeof(receiver));if(!r){error(env,"allocation",ENOMEM);return 0;}
    r->fd=dup(fd);if(r->fd<0){error(env,"dup",errno);release(r);return 0;}
    int rc=rtlsdr_open_fd(&r->dev,r->fd);
    if(rc<0||!r->dev){error(env,"open USB",rc);release(r);return 0;}
    enum rtlsdr_tuner type=rtlsdr_get_tuner_type(r->dev);
    if(type!=RTLSDR_TUNER_R820T&&type!=RTLSDR_TUNER_R828D){error(env,"tuner unsupported",type);release(r);return 0;}
    char manufacturer[256]={0},product[256]={0};
    rtlsdr_get_usb_strings(r->dev,manufacturer,product,NULL);
    int v4=(type==RTLSDR_TUNER_R828D && strcmp(manufacturer,"RTLSDRBlog")==0 && strcmp(product,"Blog V4")==0);
    if(type==RTLSDR_TUNER_R828D&&!v4){error(env,"R828D non-Blog-V4 profile unsupported",type);release(r);return 0;}
    if(v4&&direct!=0){error(env,"V4 direct sampling must be off",EINVAL);release(r);return 0;}
    if(direct&&hz>=24000000){error(env,"direct sampling HF only",EINVAL);release(r);return 0;}
    const char *stage="bias tee off";rc=rtlsdr_set_bias_tee(r->dev,0);if(rc<0)goto failed;
    stage="sample rate";rc=rtlsdr_set_sample_rate(r->dev,(uint32_t)rate);if(rc<0)goto failed;
    if(ppm){stage="PPM";rc=rtlsdr_set_freq_correction(r->dev,ppm);if(rc<0)goto failed;}
    if(direct){stage="direct Q";rc=rtlsdr_set_direct_sampling(r->dev,direct);if(rc<0)goto failed;}
    stage="frequency";rc=rtlsdr_set_center_freq(r->dev,(uint32_t)hz);if(rc<0)goto failed;
    if(rtlsdr_get_direct_sampling(r->dev)==0){
        stage="PLL not locked";if(rtlsdr_get_pll_locked(r->dev)==0){rc=-EIO;goto failed;}
        stage="gain mode";rc=rtlsdr_set_tuner_gain_mode(r->dev,gain!=INT32_MIN);if(rc<0)goto failed;
        if(gain!=INT32_MIN){
            int n=rtlsdr_get_tuner_gains(r->dev,NULL);int gains[128];
            if(n<=0||n>128){rc=-EINVAL;goto failed;}
            rtlsdr_get_tuner_gains(r->dev,gains);int best=0;
            for(int i=1;i<n;i++)if(abs(gains[i]-gain)<abs(gains[best]-gain))best=i;
            stage="tuner gain";rc=rtlsdr_set_tuner_gain(r->dev,gains[best]);if(rc<0)goto failed;
        }
    }
    stage="reset buffer";rc=rtlsdr_reset_buffer(r->dev);if(rc<0)goto failed;
    return (jlong)(intptr_t)r;
failed:
    error(env,stage,rc);release(r);return 0;
}
JNIEXPORT jint JNICALL Java_ro_radioiot_control_RtlNativeRx_nativeRead(JNIEnv *env,jobject thiz,jlong handle,jbyteArray data,jint off,jint len){
    (void)thiz;receiver *r=(receiver*)(intptr_t)handle;
    if(!r||!data||off<0||len<1||len>sizeof(r->buffer)||off>(*env)->GetArrayLength(env,data)-len){error(env,"read bounds",EINVAL);return -1;}
    int actual=0;int rc=rtlsdr_read_sync_timeout(r->dev,r->buffer,len,&actual,1500);
    if(actual>0){(*env)->SetByteArrayRegion(env,data,off,actual,(jbyte*)r->buffer);return actual;}
    error(env,"read USB",rc==0?LIBUSB_ERROR_TIMEOUT:rc);return -1;
}
JNIEXPORT jstring JNICALL Java_ro_radioiot_control_RtlNativeRx_nativeInfo(JNIEnv *env,jobject thiz,jlong handle){
    (void)thiz;receiver *r=(receiver*)(intptr_t)handle;
    if(!r)return (*env)->NewStringUTF(env,"RTL-SDR");
    int type=rtlsdr_get_tuner_type(r->dev);
    char desc[160];snprintf(desc,sizeof(desc),"RTL-SDR %s • %u Hz • %u S/s • direct %d",type==RTLSDR_TUNER_R828D?"R828D V4":"R820T/R820T2 V3",rtlsdr_get_center_freq(r->dev),rtlsdr_get_sample_rate(r->dev),rtlsdr_get_direct_sampling(r->dev));
    return (*env)->NewStringUTF(env,desc);
}
JNIEXPORT void JNICALL Java_ro_radioiot_control_RtlNativeRx_nativeClose(JNIEnv *env,jobject thiz,jlong handle){(void)env;(void)thiz;release((receiver*)(intptr_t)handle);}
