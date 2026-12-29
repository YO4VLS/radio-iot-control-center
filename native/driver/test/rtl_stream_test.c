/* SPDX-License-Identifier: GPL-3.0-or-later
 * The real JNI adapter over a simulated librtlsdr; no hardware and no Android. See run.sh. */
#include <stdatomic.h>
#include "../rtl_android.c"
#define CHECK(x) do{if(!(x)){fprintf(stderr,"FAIL line %d: %s\n",__LINE__,#x);exit(1);}}while(0)
struct rtlsdr_dev{int unused;};
static struct rtlsdr_dev device;
static atomic_int running,cancelled,closed_running,refuse,slow_start,unplug,singles;
static atomic_llong sent;static atomic_uint hz;
int rtlsdr_open_fd(rtlsdr_dev_t **d,int fd){(void)fd;*d=&device;return 0;}
int rtlsdr_close(rtlsdr_dev_t *d){(void)d;if(running)closed_running=1;return 0;}
int rtlsdr_read_sync_timeout(rtlsdr_dev_t *d,void *b,int len,int *n,unsigned t){(void)d;(void)t;CHECK(!running);singles++;memset(b,7,(size_t)len);*n=len;return 0;}
int rtlsdr_read_async(rtlsdr_dev_t *d,rtlsdr_read_async_cb_t cb,void *ctx,uint32_t num,uint32_t len){
    (void)d;CHECK(num==TRANSFERS&&len==TRANSFER_BYTES);if(refuse)return LIBUSB_ERROR_NO_MEM;
    if(slow_start)usleep(30000);
    cancelled=0;running=1;unsigned char *b=malloc(len);int rc=0;
    while(!cancelled){if(unplug&&sent>=unplug){rc=LIBUSB_ERROR_NO_DEVICE;break;}
        unsigned f=hz;for(uint32_t i=0;i<len;i+=2){b[i]=(unsigned char)f;b[i+1]=(unsigned char)(sent>>14);}
        cb(b,len,ctx);sent+=len;usleep(300);}
    free(b);running=0;return rc;
}
int rtlsdr_cancel_async(rtlsdr_dev_t *d){(void)d;if(!running)return -2;cancelled=1;return 0;}
int rtlsdr_set_center_freq(rtlsdr_dev_t *d,uint32_t f){(void)d;hz=f;usleep(2000);return 0;}
enum rtlsdr_tuner rtlsdr_get_tuner_type(rtlsdr_dev_t *d){(void)d;return RTLSDR_TUNER_R828D;}
#define ZERO(name,...) int name(__VA_ARGS__){return 0;}
ZERO(rtlsdr_get_tuner_gains,rtlsdr_dev_t *d __attribute__((unused)),int *g __attribute__((unused)))
ZERO(rtlsdr_set_tuner_gain,rtlsdr_dev_t *d __attribute__((unused)),int g __attribute__((unused)))
ZERO(rtlsdr_set_bias_tee,rtlsdr_dev_t *d __attribute__((unused)),int g __attribute__((unused)))
ZERO(rtlsdr_set_sample_rate,rtlsdr_dev_t *d __attribute__((unused)),uint32_t g __attribute__((unused)))
ZERO(rtlsdr_set_freq_correction,rtlsdr_dev_t *d __attribute__((unused)),int g __attribute__((unused)))
ZERO(rtlsdr_set_direct_sampling,rtlsdr_dev_t *d __attribute__((unused)),int g __attribute__((unused)))
ZERO(rtlsdr_get_direct_sampling,rtlsdr_dev_t *d __attribute__((unused)))
ZERO(rtlsdr_set_tuner_gain_mode,rtlsdr_dev_t *d __attribute__((unused)),int g __attribute__((unused)))
ZERO(rtlsdr_reset_buffer,rtlsdr_dev_t *d __attribute__((unused)))
ZERO(rtlsdr_set_testmode,rtlsdr_dev_t *d __attribute__((unused)),int g __attribute__((unused)))
ZERO(rtlsdr_read_eeprom,rtlsdr_dev_t *d __attribute__((unused)),uint8_t *b __attribute__((unused)),uint8_t o __attribute__((unused)),uint16_t n __attribute__((unused)))
ZERO(rtlsdr_i2c_write_fn,void *d __attribute__((unused)),uint8_t a __attribute__((unused)),uint8_t *b __attribute__((unused)),int n __attribute__((unused)))
ZERO(rtlsdr_i2c_read_fn,void *d __attribute__((unused)),uint8_t a __attribute__((unused)),uint8_t *b __attribute__((unused)),int n __attribute__((unused)))
void rtlsdr_set_i2c_repeater(rtlsdr_dev_t *d,int on){(void)d;(void)on;}
int rtlsdr_get_pll_locked(rtlsdr_dev_t *d){(void)d;return 1;}
int rtlsdr_get_usb_strings(rtlsdr_dev_t *d,char *m,char *p,char *s){(void)d;(void)s;strcpy(m,"RTLSDRBlog");strcpy(p,"Blog V4");return 0;}
uint32_t rtlsdr_get_center_freq(rtlsdr_dev_t *d){(void)d;return hz;}
uint32_t rtlsdr_get_sample_rate(rtlsdr_dev_t *d){(void)d;return 2048000;}

/* Just enough of JNI: one Java byte array, one long array and the last exception. */
static jbyte java[131072];static jlong longs[4];static char thrown[200];
static jclass jFind(JNIEnv *e,const char *n){(void)e;(void)n;return (jclass)java;}
static jint jThrow(JNIEnv *e,jclass c,const char *m){(void)e;(void)c;snprintf(thrown,sizeof thrown,"%s",m);return 0;}
static jsize jLength(JNIEnv *e,jarray a){(void)e;(void)a;return sizeof java;}
static void jBytes(JNIEnv *e,jbyteArray a,jsize at,jsize n,const jbyte *b){(void)e;(void)a;memcpy(java+at,b,(size_t)n);}
static jlongArray jNew(JNIEnv *e,jsize n){(void)e;(void)n;return (jlongArray)longs;}
static void jLongs(JNIEnv *e,jlongArray a,jsize at,jsize n,const jlong *b){(void)e;(void)a;memcpy(longs+at,b,(size_t)n*sizeof(jlong));}
static struct JNINativeInterface_ table;static JNIEnv env=&table;
#define CALL(name,...) Java_ro_radioiot_control_RtlNativeRx_##name(&env,NULL,__VA_ARGS__)
static jlong open_rx(void){thrown[0]=0;sent=0;singles=0;jlong h=CALL(nativeOpen,dup(0),100,2048000,INT32_MIN,0,0);if(!h){hz=0;h=CALL(nativeOpen,dup(0),100000000,2048000,INT32_MIN,0,0);}CHECK(h);thrown[0]=0;return h;}
static void full(jlong h,int n){int at=0;while(at<n){int k=CALL(nativeRead,h,(jbyteArray)java,at,n-at);CHECK(k>0);at+=k;}}
int main(void){
    table.FindClass=jFind;table.ThrowNew=jThrow;table.GetArrayLength=jLength;table.SetByteArrayRegion=jBytes;table.NewLongArray=jNew;table.SetLongArrayRegion=jLongs;
    /* Continuous reading: consecutive block numbers, nothing lost, no single reads. */
    jlong h=open_rx();int last=-1;
    for(int i=0;i<600;i++){full(h,TRANSFER_BYTES);int v=(unsigned char)java[1];CHECK(last<0||v==((last+1)&255));last=v;}
    CHECK(CALL(nativeStats,h)&&longs[0]==0&&longs[1]==1&&singles==0);
    /* After a move no sample of the old frequency is left, except the one transfer being filled. */
    usleep(20000);CHECK(CALL(nativeTune,h,200000003)==0);full(h,TRANSFER_BYTES);full(h,2);CHECK((unsigned char)java[0]==(200000003&255));
    /* A pause longer than the ring is counted, in whole I/Q pairs. */
    while(sent<16*1024*1024)usleep(10000);
    full(h,TRANSFER_BYTES);CALL(nativeStats,h);CHECK(longs[0]>RING_BYTES/2&&longs[0]<sent&&longs[0]%2==0);
    CALL(nativeClose,h);CHECK(!running&&!closed_running);
    /* Closed before the first read, and right after it, while the transfers are only being prepared. */
    h=open_rx();CALL(nativeClose,h);
    slow_start=1;for(int i=0;i<10;i++){h=open_rx();CHECK(CALL(nativeRead,h,(jbyteArray)java,0,2)==2);CALL(nativeClose,h);}
    for(int i=0;i<10;i++){h=open_rx();start_stream((receiver*)(intptr_t)h);usleep(i*4000);CALL(nativeClose,h);CHECK(!running&&!closed_running);}
    slow_start=0;
    /* A USB host that refuses several transfers: reception goes on as before. */
    refuse=1;h=open_rx();full(h,TRANSFER_BYTES);full(h,TRANSFER_BYTES);CHECK(singles==2&&!thrown[0]);CALL(nativeStats,h);CHECK(longs[1]==0);CALL(nativeClose,h);refuse=0;
    /* Unplugged: what arrived is delivered, then an error, not silence. */
    unplug=5*TRANSFER_BYTES;h=open_rx();full(h,5*TRANSFER_BYTES);CHECK(CALL(nativeRead,h,(jbyteArray)java,0,16)==-1&&strstr(thrown,"read USB: -4"));CALL(nativeClose,h);CHECK(!closed_running);unplug=0;
    puts("PASS: continuous RTL stream, retune, overrun, early close, fallback and unplug (simulated USB)");return 0;
}
