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
#include <pthread.h>
#include <time.h>
#include <sys/resource.h>
#include <sys/syscall.h>
#include "rtl-sdr.h"
#include "libusb.h"
#include "iq_ring.h"

int rtlsdr_open_fd(rtlsdr_dev_t **out_dev, int fd);
int rtlsdr_read_sync_timeout(rtlsdr_dev_t *dev, void *buf, int len, int *n_read, unsigned timeout_ms);
typedef struct {
    rtlsdr_dev_t *dev;
    int fd;
    /* 0 not started, 1 several transfers wait in the USB host, 2 one read after another. */
    int mode;
    pthread_t worker;
    iq_ring ring;
    unsigned char buffer[131072];
} receiver;

/* 15 transfers of 16 KiB are about 120 ms at 2.048 MS/s; the ring holds about half a second more. */
#define TRANSFERS 15
#define TRANSFER_BYTES 16384
#define RING_BYTES (2*1024*1024)
static void on_samples(unsigned char *b,uint32_t n,void *ctx){iq_ring_push(&((receiver*)ctx)->ring,b,n);}
static void *serve(void *ctx){
    receiver *r=ctx;
    /* The value of THREAD_PRIORITY_URGENT_AUDIO; a refusal changes nothing else. */
    setpriority(PRIO_PROCESS,(id_t)syscall(SYS_gettid),-19);
    iq_ring_end(&r->ring,rtlsdr_read_async(r->dev,on_samples,r,TRANSFERS,TRANSFER_BYTES));return NULL;
}
static void stop_stream(receiver *r){
    if(r->mode==1){
        /* A cancel sent before the first transfer has no effect, so it is repeated until the thread is done. */
        for(;;){
            pthread_mutex_lock(&r->ring.lock);int ended=r->ring.ended;pthread_mutex_unlock(&r->ring.lock);
            if(ended)break;
            rtlsdr_cancel_async(r->dev);usleep(5000);
        }
        pthread_join(r->worker,NULL);
    }
    iq_ring_free(&r->ring);r->mode=2;
}
static void start_stream(receiver *r){
    r->mode=2;
    if(iq_ring_init(&r->ring,RING_BYTES)<0)return;
    if(pthread_create(&r->worker,NULL,serve,r)==0)r->mode=1;else iq_ring_free(&r->ring);
}

static void error(JNIEnv *env, const char *stage, int code){
    char msg[180];snprintf(msg,sizeof(msg),"RTL-SDR %s: %d",stage,code);
    jclass cls=(*env)->FindClass(env,"java/io/IOException");
    if(cls) (*env)->ThrowNew(env,cls,msg);
}
static const char *tuner_name(int type){
    switch(type){case RTLSDR_TUNER_E4000:return "E4000";case RTLSDR_TUNER_FC0012:return "FC0012";case RTLSDR_TUNER_FC0013:return "FC0013";
        case RTLSDR_TUNER_FC2580:return "FC2580";case RTLSDR_TUNER_R820T:return "R820T/R820T2";case RTLSDR_TUNER_R828D:return "R828D";default:return "tuner necunoscut";}
}
/* Sets the step of the tuner nearest to the wanted gain, in tenths of a decibel. */
static int nearest_gain(rtlsdr_dev_t *dev,int gain){
    int n=rtlsdr_get_tuner_gains(dev,NULL);int gains[128];
    if(n<=0||n>128)return -EINVAL;
    rtlsdr_get_tuner_gains(dev,gains);int best=0;
    for(int i=1;i<n;i++)if(abs(gains[i]-gain)<abs(gains[best]-gain))best=i;
    return rtlsdr_set_tuner_gain(dev,gains[best]);
}
static void release(receiver *r){
    if (!r) return;
    stop_stream(r);
    if(r->dev){rtlsdr_set_bias_tee(r->dev,0);rtlsdr_close(r->dev);}
    if(r->fd>=0)close(r->fd);
    free(r);
}
JNIEXPORT jlong JNICALL Java_ro_radioiot_control_RtlNativeRx_nativeOpen(JNIEnv *env,jobject thiz,jint fd,jlong hz,jint rate,jint gain,jint ppm,jint direct){
    (void)thiz;
    if (fd<0||hz<500000||hz>2200000000LL||rate<225001||rate>3200000||ppm< -200||ppm>200||direct<0||direct>2){error(env,"config",EINVAL);return 0;}
    receiver *r=calloc(1,sizeof(receiver));if(!r){error(env,"allocation",ENOMEM);return 0;}
    r->fd=dup(fd);if(r->fd<0){error(env,"dup",errno);release(r);return 0;}
    int rc=rtlsdr_open_fd(&r->dev,r->fd);
    if(rc<0||!r->dev){error(env,"open USB",rc);release(r);return 0;}
    enum rtlsdr_tuner type=rtlsdr_get_tuner_type(r->dev);
    /* Without a known tuner only the direct input of the RTL2832U can be used. */
    if(type==RTLSDR_TUNER_UNKNOWN&&!direct){error(env,"tuner necunoscut",type);release(r);return 0;}
    if((type==RTLSDR_TUNER_R820T||type==RTLSDR_TUNER_R828D)&&hz>1766000000LL){error(env,"peste limita tunerului",EINVAL);release(r);return 0;}
    char manufacturer[256]={0},product[256]={0};
    rtlsdr_get_usb_strings(r->dev,manufacturer,product,NULL);
    int v4=(type==RTLSDR_TUNER_R828D && strcmp(manufacturer,"RTLSDRBlog")==0 && strcmp(product,"Blog V4")==0);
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
        if(gain!=INT32_MIN){stage="tuner gain";rc=nearest_gain(r->dev,gain);if(rc<0)goto failed;}
    }
    stage="reset buffer";rc=rtlsdr_reset_buffer(r->dev);if(rc<0)goto failed;
    return (jlong)(intptr_t)r;
failed:
    error(env,stage,rc);release(r);return 0;
}
/* One transfer at a time: between two calls the stick has nowhere to put its samples. Only for tests and as a fallback. */
static jint read_single(JNIEnv *env,receiver *r,jbyteArray data,jint off,jint len){
    if(!r||!data||off<0||len<1||len>sizeof(r->buffer)||off>(*env)->GetArrayLength(env,data)-len){error(env,"read bounds",EINVAL);return -1;}
    int actual=0;int rc=rtlsdr_read_sync_timeout(r->dev,r->buffer,len,&actual,1500);
    if(actual>0){(*env)->SetByteArrayRegion(env,data,off,actual,(jbyte*)r->buffer);return actual;}
    error(env,"read USB",rc==0?LIBUSB_ERROR_TIMEOUT:rc);return -1;
}
JNIEXPORT jint JNICALL Java_ro_radioiot_control_RtlNativeRx_nativeRead(JNIEnv *env,jobject thiz,jlong handle,jbyteArray data,jint off,jint len){
    (void)thiz;receiver *r=(receiver*)(intptr_t)handle;
    if(!r||!data||off<0||len<1||len>sizeof(r->buffer)||off>(*env)->GetArrayLength(env,data)-len){error(env,"read bounds",EINVAL);return -1;}
    if(!r->mode)start_stream(r);
    if(r->mode==1){
        int n=iq_ring_pop(&r->ring,r->buffer,(size_t)len,1500);
        if(n>0){(*env)->SetByteArrayRegion(env,data,off,n,(jbyte*)r->buffer);return n;}
        if(n==0){error(env,"read USB",LIBUSB_ERROR_TIMEOUT);return -1;}
        int code=r->ring.code;
        /* Some USB hosts refuse several transfers. When not even one sample came, read as before. */
        if(r->ring.total>0){error(env,"read USB",code?code:LIBUSB_ERROR_NO_DEVICE);return -1;}
        stop_stream(r);rtlsdr_reset_buffer(r->dev);
    }
    return read_single(env,r,data,off,len);
}
/* {bytes lost because the application was late, 1 when several transfers wait in the USB host}. Called by the reading thread. */
JNIEXPORT jlongArray JNICALL Java_ro_radioiot_control_RtlNativeRx_nativeStats(JNIEnv *env,jobject thiz,jlong handle){
    (void)thiz;receiver *r=(receiver*)(intptr_t)handle;if(!r)return NULL;
    jlong v[2]={r->mode==1?iq_ring_lost(&r->ring):0,r->mode==1};
    jlongArray out=(*env)->NewLongArray(env,2);if(out)(*env)->SetLongArrayRegion(env,out,0,2,v);return out;
}
/* Both are called by the thread that reads, between two reads: the stream stays open. */
JNIEXPORT jint JNICALL Java_ro_radioiot_control_RtlNativeRx_nativeTune(JNIEnv *env,jobject thiz,jlong handle,jlong hz){
    (void)env;(void)thiz;receiver *r=(receiver*)(intptr_t)handle;if(!r||hz<500000||hz>2200000000LL)return -EINVAL;
    int direct=rtlsdr_get_direct_sampling(r->dev);if(direct&&hz>=24000000)return -EINVAL;
    enum rtlsdr_tuner type=rtlsdr_get_tuner_type(r->dev);
    if((type==RTLSDR_TUNER_R820T||type==RTLSDR_TUNER_R828D)&&hz>1766000000LL)return -EINVAL;
    int rc=rtlsdr_set_center_freq(r->dev,(uint32_t)hz);if(r->mode==1)iq_ring_clear(&r->ring);if(rc<0)return rc;
    return !direct&&rtlsdr_get_pll_locked(r->dev)==0?-EIO:0;
}
JNIEXPORT jint JNICALL Java_ro_radioiot_control_RtlNativeRx_nativeGain(JNIEnv *env,jobject thiz,jlong handle,jint gain){
    (void)env;(void)thiz;receiver *r=(receiver*)(intptr_t)handle;if(!r)return -EINVAL;if(rtlsdr_get_direct_sampling(r->dev))return 0;
    int rc=rtlsdr_set_tuner_gain_mode(r->dev,gain!=INT32_MIN);return rc<0||gain==INT32_MIN?rc:nearest_gain(r->dev,gain);
}
JNIEXPORT jstring JNICALL Java_ro_radioiot_control_RtlNativeRx_nativeInfo(JNIEnv *env,jobject thiz,jlong handle){
    (void)thiz;receiver *r=(receiver*)(intptr_t)handle;
    if(!r)return (*env)->NewStringUTF(env,"RTL-SDR");
    /* The tuner is what was measured on the bus; the model name is only what the stick says about itself. */
    char manufacturer[256]={0},product[256]={0};rtlsdr_get_usb_strings(r->dev,manufacturer,product,NULL);
    for(char *c=product;*c;c++)if(*c<32||*c>126)*c='?';
    char desc[240];snprintf(desc,sizeof(desc),"RTL-SDR %s • %.40s • %u Hz • %u S/s • direct %d",tuner_name(rtlsdr_get_tuner_type(r->dev)),product,rtlsdr_get_center_freq(r->dev),rtlsdr_get_sample_rate(r->dev),rtlsdr_get_direct_sampling(r->dev));
    return (*env)->NewStringUTF(env,desc);
}
JNIEXPORT void JNICALL Java_ro_radioiot_control_RtlNativeRx_nativeClose(JNIEnv *env,jobject thiz,jlong handle){(void)env;(void)thiz;release((receiver*)(intptr_t)handle);}

/* ---- Diagnostics. Read only: no EEPROM write, no bias tee, no transmission. ---- */
#define DIAG(name) Java_ro_radioiot_control_RtlDiag_##name
JNIEXPORT jlong JNICALL DIAG(nativeOpen)(JNIEnv *env,jobject thiz,jint fd,jint rate){
    (void)thiz;receiver *r=calloc(1,sizeof(receiver));if(!r){error(env,"allocation",ENOMEM);return 0;}
    r->fd=dup(fd);if(r->fd<0){error(env,"dup",errno);release(r);return 0;}
    int rc=rtlsdr_open_fd(&r->dev,r->fd);if(rc<0||!r->dev){error(env,"open USB",rc);release(r);return 0;}
    rtlsdr_set_bias_tee(r->dev,0);
    rc=rtlsdr_set_sample_rate(r->dev,(uint32_t)rate);if(rc<0){error(env,"sample rate",rc);release(r);return 0;}
    return (jlong)(intptr_t)r;
}
/* Chips that librtlsdr does not know. Identity registers as in the Linux driver rtl28xxu; only read. */
void rtlsdr_set_i2c_repeater(rtlsdr_dev_t *dev,int on);
int rtlsdr_i2c_write_fn(void *dev,uint8_t addr,uint8_t *buf,int len);
int rtlsdr_i2c_read_fn(void *dev,uint8_t addr,uint8_t *buf,int len);
static int other_tuner(rtlsdr_dev_t *dev){
    static const struct {uint8_t addr,reg,len,a,b;int type;} known[]={
        {0xc0,0x7e,2,0x23,0x28,7},{0xc0,0x00,1,0x85,0,8},{0xc0,0x00,1,0x9e,0,9},{0xc0,0x00,1,0x9c,0,9},{0xc0,0x00,1,0x38,0,10},{0xc0,0xd9,1,0x14,0,11},{0xc0,0x00,2,0xc7,0x60,12}};
    int found=0;rtlsdr_set_i2c_repeater(dev,1);
    for(unsigned i=0;!found&&i<sizeof(known)/sizeof(known[0]);i++){
        uint8_t reg=known[i].reg,v[2]={0,0};
        if(rtlsdr_i2c_write_fn(dev,known[i].addr,&reg,1)<0||rtlsdr_i2c_read_fn(dev,known[i].addr,v,known[i].len)<0)continue;
        if(v[0]==known[i].a&&(known[i].len==1||v[1]==known[i].b))found=known[i].type;
    }
    rtlsdr_set_i2c_repeater(dev,0);return found;
}
JNIEXPORT jint JNICALL DIAG(nativeTuner)(JNIEnv *env,jobject thiz,jlong h){
    (void)env;(void)thiz;receiver *r=(receiver*)(intptr_t)h;if(!r)return 0;
    int type=(int)rtlsdr_get_tuner_type(r->dev);return type==RTLSDR_TUNER_UNKNOWN?other_tuner(r->dev):type;
}
/* The 256 bytes, or NULL when the memory does not answer. */
JNIEXPORT jbyteArray JNICALL DIAG(nativeEeprom)(JNIEnv *env,jobject thiz,jlong h){
    (void)thiz;receiver *r=(receiver*)(intptr_t)h;if(!r)return NULL;
    uint8_t data[256];if(rtlsdr_read_eeprom(r->dev,data,0,256)<0)return NULL;
    jbyteArray out=(*env)->NewByteArray(env,256);if(out)(*env)->SetByteArrayRegion(env,out,0,256,(jbyte*)data);return out;
}
/* 1 locked, 0 not locked, 2 tuned but this tuner does not report a lock, 3 direct input, negative when refused. */
JNIEXPORT jint JNICALL DIAG(nativeTune)(JNIEnv *env,jobject thiz,jlong h,jlong hz){
    (void)env;(void)thiz;receiver *r=(receiver*)(intptr_t)h;if(!r||hz<500000||hz>2300000000LL)return -EINVAL;
    int rc=rtlsdr_set_center_freq(r->dev,(uint32_t)hz);
    int lock=rtlsdr_get_pll_locked(r->dev);
    if(lock==-2)return rc<0?rc:3;
    if(lock==0)return 0;
    /* The E4000 driver reads the lock bit itself and refuses the frequency without it. */
    if(rtlsdr_get_tuner_type(r->dev)==RTLSDR_TUNER_E4000)return rc==0?1:0;
    if(rc!=0)return rc<0?rc:-EIO;
    return lock==1?1:2;
}
JNIEXPORT jintArray JNICALL DIAG(nativeGains)(JNIEnv *env,jobject thiz,jlong h){
    (void)thiz;receiver *r=(receiver*)(intptr_t)h;if(!r)return NULL;int gains[128];int n=rtlsdr_get_tuner_gains(r->dev,NULL);
    if(n<0||n>128)n=0;
    if(n)rtlsdr_get_tuner_gains(r->dev,gains);
    jintArray out=(*env)->NewIntArray(env,n);if(out&&n)(*env)->SetIntArrayRegion(env,out,0,n,(jint*)gains);return out;
}
JNIEXPORT jint JNICALL DIAG(nativeGain)(JNIEnv *env,jobject thiz,jlong h,jint tenths){
    (void)env;(void)thiz;receiver *r=(receiver*)(intptr_t)h;if(!r)return -EINVAL;
    int rc=rtlsdr_set_tuner_gain_mode(r->dev,1);return rc<0?rc:rtlsdr_set_tuner_gain(r->dev,tenths);
}
JNIEXPORT jint JNICALL DIAG(nativeReset)(JNIEnv *env,jobject thiz,jlong h){(void)env;(void)thiz;receiver *r=(receiver*)(intptr_t)h;return r?rtlsdr_reset_buffer(r->dev):-EINVAL;}
JNIEXPORT jint JNICALL DIAG(nativeRead)(JNIEnv *env,jobject thiz,jlong h,jbyteArray data,jint off,jint len){(void)thiz;return read_single(env,(receiver*)(intptr_t)h,data,off,len);}
JNIEXPORT void JNICALL DIAG(nativeClose)(JNIEnv *env,jobject thiz,jlong h){(void)env;(void)thiz;release((receiver*)(intptr_t)h);}

/* The chip sends a counter instead of samples, so every break in the sequence is a place where data was lost. */
typedef struct {rtlsdr_dev_t *dev;int seen,finished;unsigned char next;long long bytes,gaps;double first,last;double until;pthread_mutex_t lock;pthread_cond_t end;} stream;
static double seconds(void){struct timespec t;clock_gettime(CLOCK_MONOTONIC,&t);return t.tv_sec+t.tv_nsec/1e9;}
static void count(stream *s,const unsigned char *b,unsigned n){
    double now=seconds();
    /* The first blocks may still hold samples from before the counter was switched on. */
    if(++s->seen<=4){if(n)s->next=(unsigned char)(b[n-1]+1);s->first=now;return;}
    for(unsigned i=0;i<n;i++){if(b[i]!=s->next)s->gaps++;s->next=(unsigned char)(b[i]+1);}
    s->bytes+=n;s->last=now;
}
static void on_block(unsigned char *b,uint32_t n,void *ctx){count((stream*)ctx,b,n);}
static void *stop_later(void *ctx){
    stream *s=ctx;struct timespec t;clock_gettime(CLOCK_REALTIME,&t);t.tv_sec+=(time_t)s->until;
    pthread_mutex_lock(&s->lock);while(!s->finished&&pthread_cond_timedwait(&s->end,&s->lock,&t)==0){}
    int cancel=!s->finished;pthread_mutex_unlock(&s->lock);if(cancel)rtlsdr_cancel_async(s->dev);return NULL;
}
/* queued: several transfers wait in the USB host, as in rtl_test and in reception since 0.72. Otherwise one read after another, as before. */
JNIEXPORT jlongArray JNICALL DIAG(nativeStream)(JNIEnv *env,jobject thiz,jlong h,jint secs,jboolean queued){
    (void)thiz;receiver *r=(receiver*)(intptr_t)h;if(!r||secs<1||secs>30)return NULL;
    stream s;memset(&s,0,sizeof(s));s.dev=r->dev;s.until=secs;pthread_mutex_init(&s.lock,NULL);pthread_cond_init(&s.end,NULL);
    int rc=rtlsdr_set_testmode(r->dev,1);if(rc>=0)rc=rtlsdr_reset_buffer(r->dev);
    if(rc>=0&&queued){
        pthread_t timer;if(pthread_create(&timer,NULL,stop_later,&s)==0){
            rc=rtlsdr_read_async(r->dev,on_block,&s,0,65536);
            pthread_mutex_lock(&s.lock);s.finished=1;pthread_cond_signal(&s.end);pthread_mutex_unlock(&s.lock);pthread_join(timer,NULL);
        }else rc=-EAGAIN;
    }else if(rc>=0){
        double end=seconds()+secs;
        while(seconds()<end){int n=0;rc=rtlsdr_read_sync_timeout(r->dev,r->buffer,sizeof(r->buffer),&n,1500);if(n>0)count(&s,r->buffer,(unsigned)n);if(rc<0)break;}
    }
    rtlsdr_set_testmode(r->dev,0);rtlsdr_reset_buffer(r->dev);pthread_mutex_destroy(&s.lock);pthread_cond_destroy(&s.end);
    jlong v[4]={s.bytes,s.gaps,(jlong)((s.last-s.first)*1000),rc};
    jlongArray out=(*env)->NewLongArray(env,4);if(out)(*env)->SetLongArrayRegion(env,out,0,4,v);return out;
}
