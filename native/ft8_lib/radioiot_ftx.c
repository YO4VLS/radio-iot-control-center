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
#define OUTPUT_CAP 8192
static int decode_slot(const short *pcm, int n, int ft4, char *out, size_t cap) {
    monitor_config_t cfg={.f_min=200,.f_max=3000,.sample_rate=12000,.time_osr=2,.freq_osr=2,.protocol=ft4?FTX_PROTOCOL_FT4:FTX_PROTOCOL_FT8};
    monitor_t mon;
    monitor_init(&mon,&cfg);
    int slot=ft4?90000:180000;
    float *block=calloc(mon.block_size,sizeof(float));
    if(!block){monitor_free(&mon);return -1;}
    for(int pos=0;pos+mon.block_size<=slot;pos+=mon.block_size){
        for(int i=0;i<mon.block_size;i++) block[i]=pos+i<n?pcm[pos+i]/32768.0f:0;
        monitor_process(&mon,block);
    }
    free(block);
    ftx_candidate_t candidates[140];
    int count=ftx_find_candidates(&mon.wf,140,candidates,10);
    ftx_message_t seen[50]; int used=0; size_t off=0;
    for(int i=0;i<count&&used<50;i++){
        ftx_message_t m; ftx_decode_status_t status;
        if(!ftx_decode_candidate(&mon.wf,&candidates[i],25,&m,&status))continue;
        int dup=0;
        for(int k=0;k<used;k++)if(!memcmp(seen[k].payload,m.payload,sizeof(m.payload)))dup=1;
        if(dup)continue;
        char line[FTX_MAX_MESSAGE_LENGTH]={0}; ftx_message_offsets_t offsets;
        if(ftx_message_decode(&m,NULL,line,&offsets)!=FTX_MESSAGE_RC_OK)continue;
        seen[used++]=m;
        float hz=(mon.min_bin+candidates[i].freq_offset+(float)candidates[i].freq_sub/mon.wf.freq_osr)/mon.symbol_period;
        float dt=(candidates[i].time_offset+(float)candidates[i].time_sub/mon.wf.time_osr)*mon.symbol_period;
        int result=snprintf(out+off,cap-off,"%.0f Hz | dt %+.2f s | sync %d | %s\n",hz,dt,candidates[i].score,line);
        if(result<0||(size_t)result>=cap-off)break;
        off+=(size_t)result;
    }
    monitor_free(&mon);return used;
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
