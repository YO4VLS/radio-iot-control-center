/* Radio & IoT Control Center: bounded FT8/FT4 PCM bridge. */
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include <ft8/decode.h>
#include <ft8/message.h>
#include <common/monitor.h>
#ifdef __ANDROID__
#include <jni.h>
#endif
#include <math.h>
#include <ft8/encode.h>
#define OUTPUT_CAP 16384
#define MAX_CANDIDATES 400
#define MAX_MESSAGES 100
#define RATE 12000
#define TAU 6.283185307179586

/* Callsigns heard in full, so that later slots can name the stations sent only as a hash.
 * The decoder runs on one thread at a time; the table is a small ring. */
#define CALLS 512
static struct { char call[12]; uint32_t n22; } calls[CALLS];
static int calls_next;
static bool lookup_call(ftx_callsign_hash_type_t type, uint32_t hash, char *out) {
    int shift=type==FTX_CALLSIGN_HASH_22_BITS?0:type==FTX_CALLSIGN_HASH_12_BITS?10:12;
    for(int i=1;i<=CALLS;i++){int k=(calls_next-i+CALLS)%CALLS;
        if(calls[k].call[0]&&(calls[k].n22>>shift)==hash){strcpy(out,calls[k].call);return true;}}
    out[0]=0;return false;
}
static void save_call(const char *call, uint32_t n22) {
    if(!call[0]||strlen(call)>=sizeof(calls[0].call))return;
    for(int i=0;i<CALLS;i++)if(calls[i].call[0]&&calls[i].n22==n22){strcpy(calls[i].call,call);return;}
    strcpy(calls[calls_next].call,call);calls[calls_next].n22=n22;calls_next=(calls_next+1)%CALLS;
}
static ftx_callsign_hash_interface_t call_table={lookup_call,save_call};

/* Phase of the transmitted GFSK signal relative to its lowest tone. */
static void gfsk_phase(const uint8_t *tones,int count,int sps,int ft4,double *phase) {
    double bt=ft4?1.0:2.0,k=5.336446,sum=0;
    float *pulse=malloc(3*sps*sizeof(float));if(!pulse){memset(phase,0,sizeof(double)*count*sps);return;}
    for(int i=0;i<3*sps;i++){double t=(double)i/sps-1.5;pulse[i]=(float)((erf(k*bt*(t+.5))-erf(k*bt*(t-.5)))/2);}
    for(int s=0;s<count;s++){
        int before=tones[s?s-1:0],after=tones[s+1<count?s+1:s];
        for(int i=0;i<sps;i++){phase[s*sps+i]=sum;sum+=TAU/sps*(before*pulse[i+2*sps]+tones[s]*pulse[i+sps]+after*pulse[i]);}
    }
    free(pulse);
}
/* Coherent energy, symbol by symbol, of the known signal at one start sample and frequency. */
static double match(const float *audio,int n,const double *phase,int count,int sps,int start,double hz,int step) {
    double total=0;
    for(int s=0;s<count;s+=step){
        double re=0,im=0;double w=TAU*hz/RATE,c=cos(8*w),d=sin(8*w);double or=1,oi=0;
        for(int i=0;i<sps;i+=8){int at=start+s*sps+i;
            if(at>=0&&at<n){double p=phase[s*sps+i];double pr=cos(p),pi=sin(p);double rr=pr*or-pi*oi,ri=pr*oi+pi*or;re+=audio[at]*rr;im-=audio[at]*ri;}
            double t=or*c-oi*d;oi=or*d+oi*c;or=t;}
        total+=re*re+im*im;
    }
    return total;
}
/* Removes one decoded signal, following its slowly changing amplitude and phase; returns its power. */
static double subtract(float *audio,int n,const uint8_t *tones,int count,int sps,int ft4,double *hz,int *start) {
    int len=count*sps;double *phase=malloc(len*sizeof(double)),*re=malloc((len+1)*sizeof(double)),*im=malloc((len+1)*sizeof(double));float *ref=malloc(2*len*sizeof(float));
    double power=0;
    if(phase&&re&&im&&ref){
        gfsk_phase(tones,count,sps,ft4,phase);
        double best=-1,f0=*hz,df=(double)RATE/sps;int s0=*start,step=ft4?2:3;
        for(int a=-8;a<=8;a++)for(int b=-2;b<=2;b++){double m=match(audio,n,phase,count,sps,s0+a*sps/8,f0+b*df/4,step);if(m>best){best=m;*start=s0+a*sps/8;*hz=f0+b*df/4;}}
        for(int fine=32;fine<=128;fine*=4){s0=*start;f0=*hz;
            for(int a=-3;a<=3;a++)for(int b=-3;b<=3;b++){double m=match(audio,n,phase,count,sps,s0+a*sps/fine,f0+b*df*2/fine,step);if(m>best){best=m;*start=s0+a*sps/fine;*hz=f0+b*df*2/fine;}}}
        re[0]=im[0]=0;
        for(int i=0;i<len;i++){int at=*start+i;double p=phase[i]+TAU*fmod(*hz*i/RATE,1.0);ref[2*i]=(float)cos(p);ref[2*i+1]=(float)sin(p);
            double x=at>=0&&at<n?audio[at]:0;re[i+1]=re[i]+x*ref[2*i];im[i+1]=im[i]-x*ref[2*i+1];}
        int half=ft4?sps*2:sps*2/3;long used=0;
        for(int i=0;i<len;i++){int at=*start+i;if(at<0||at>=n)continue;
            int a=i-half<0?0:i-half,b=i+half>len?len:i+half;double r=(re[b]-re[a])/(b-a),q=(im[b]-im[a])/(b-a);
            power+=2*(r*r+q*q);used++;audio[at]-=(float)(2*(r*ref[2*i]-q*ref[2*i+1]));}
        if(used)power/=used;
    }
    free(phase);free(re);free(im);free(ref);return power;
}
/* Noise power in 2500 Hz around a frequency, from the quiet quarter of the waterfall. */
static double noise_near(const monitor_t *mon,double hz) {
    int hist[256]={0},total=0;int bin=(int)(hz*mon->symbol_period)-mon->min_bin;
    for(int b=0;b<mon->wf.num_blocks;b++)for(int k=bin-24;k<bin+32;k++)if(k>=0&&k<mon->wf.num_bins){hist[mon->wf.mag[b*mon->wf.block_stride+k]]++;total++;}
    int want=total/4,i=0;for(int s=0;i<255&&(s+=hist[i])<want;i++);
    return i*0.5-120.0;
}
static int decode_slot(const short *pcm, int n, int ft4, char *out, size_t cap) {
    monitor_config_t cfg={.f_min=200,.f_max=3000,.sample_rate=RATE,.time_osr=2,.freq_osr=2,.protocol=ft4?FTX_PROTOCOL_FT4:FTX_PROTOCOL_FT8};
    int slot=ft4?90000:180000,sps=ft4?576:1920,symbols=ft4?FT4_NN:FT8_NN;
    if(n>slot)n=slot;
    float *audio=calloc(slot,sizeof(float));ftx_candidate_t *candidates=malloc(MAX_CANDIDATES*sizeof(*candidates));ftx_message_t *seen=malloc(MAX_MESSAGES*sizeof(*seen));
    if(!audio||!candidates||!seen){free(audio);free(candidates);free(seen);return -1;}
    for(int i=0;i<n;i++)audio[i]=pcm[i]/32768.0f;
    monitor_t mon;monitor_init(&mon,&cfg);
    int used=0;size_t off=0;
    for(int pass=0;pass<4;pass++){
        monitor_reset(&mon);
        for(int pos=0;pos+mon.block_size<=slot;pos+=mon.block_size)monitor_process(&mon,audio+pos);
        int count=ftx_find_candidates(&mon.wf,MAX_CANDIDATES,candidates,pass?6:10),fresh=0;
        for(int i=0;i<count&&used<MAX_MESSAGES;i++){
            ftx_message_t m;ftx_decode_status_t status;
            if(!ftx_decode_candidate(&mon.wf,&candidates[i],25,&m,&status))continue;
            int dup=0;for(int k=0;k<used;k++)if(!memcmp(seen[k].payload,m.payload,sizeof(m.payload)))dup=1;
            if(dup)continue;
            char line[FTX_MAX_MESSAGE_LENGTH]={0};ftx_message_offsets_t offsets;
            if(ftx_message_decode(&m,&call_table,line,&offsets)!=FTX_MESSAGE_RC_OK)continue;
            seen[used++]=m;fresh++;
            double hz=(mon.min_bin+candidates[i].freq_offset+(double)candidates[i].freq_sub/mon.wf.freq_osr)/mon.symbol_period;
            int start=(int)((candidates[i].time_offset+(double)candidates[i].time_sub/mon.wf.time_osr)*sps);
            double noise=noise_near(&mon,hz);
            uint8_t tones[FT4_NN>FT8_NN?FT4_NN:FT8_NN];if(ft4)ft4_encode(m.payload,tones);else ft8_encode(m.payload,tones);
            double power=subtract(audio,slot,tones,symbols,sps,ft4,&hz,&start);
            int snr=(int)lrint(10*log10(power+1e-12)-noise-(ft4?37:42));if(snr<-26)snr=-26;if(snr>49)snr=49;
            int result=snprintf(out+off,cap-off,"%.0f Hz | %+d dB | dt %+.2f s | %s\n",hz,snr,(double)start/RATE-0.5,line);
            if(result<0||(size_t)result>=cap-off){out[off]=0;pass=99;break;}
            off+=(size_t)result;
        }
        if(!fresh)break;
    }
    monitor_free(&mon);free(audio);free(candidates);free(seen);return used;
}
#ifdef __ANDROID__
JNIEXPORT jstring JNICALL Java_ro_radioiot_control_NativeFt8_decodeSlot(JNIEnv *env,jobject obj,jshortArray samples,jboolean ft4){
    (void)obj;
    if(!samples)return NULL;
    int n=(*env)->GetArrayLength(env,samples);
    if(n<1000||n>(ft4?90000:180000))return NULL;
    short *pcm=(*env)->GetShortArrayElements(env,samples,NULL);
    if(!pcm)return NULL;
    char out[OUTPUT_CAP]={0};int result=decode_slot(pcm,n,ft4,out,sizeof(out));
    (*env)->ReleaseShortArrayElements(env,samples,pcm,JNI_ABORT);
    if(result<0)return NULL;
    return (*env)->NewStringUTF(env,out);
}
#else
#include "common/wave.h"
int main(int argc,char **argv){
    if(argc!=3)return 2;
    int n=180000,rate=12000,ft4=atoi(argv[2]);float *audio=calloc(n,sizeof(float));short *pcm=calloc(n,sizeof(short));
    if(load_wav(audio,&n,&rate,argv[1])<0||rate!=12000)return 3;
    for(int i=0;i<n;i++)pcm[i]=(short)(audio[i]*32767.0f);
    char out[OUTPUT_CAP]={0};int r=decode_slot(pcm,n,ft4,out,sizeof(out));puts(out);free(audio);free(pcm);return r>0?0:4;
}
#endif
