// RadioIoT strict ACARS framing, GPL-3.0. No correction of invalid CRC/parity.
#include <stdlib.h>
#include <stdio.h>
#include <string.h>
#include <stdint.h>
#include <math.h>
#include "acarsdec.h"
#ifdef __ANDROID__
#include <jni.h>
#endif
#define CAP 24000
static pthread_mutex_t lock=PTHREAD_MUTEX_INITIALIZER;
static char output[CAP];
static int outlen,frames,parity_ok;
static uint16_t crc;
static unsigned char payload[240];
static int length;
static uint16_t crcbyte(uint16_t c,unsigned char b){
    c^=b;
    for(int i=0;i<8;i++)c=(c&1)?(c>>1)^0x8408:c>>1;
    return c;
}
static void reset(channel_t *ch) {ch->Acarsstate=WSYN;ch->nbits=1;length=0;crc=0;parity_ok=1;}
static void emit(void){
    if(length<13||!parity_ok||crc||outlen>CAP-300)return;
    // Format only printable 7-bit text. Do not output invalid control bytes.
    char msg[241];
    int n=0;
    for(int i=0;i<length;i++){
        unsigned char c=payload[i]&0x7f;
        msg[n++]=(c>=32&&c<=126)?c:' ';
    }
    msg[n]=0;
    int k=snprintf(output+outlen,CAP-outlen,"ACARS CRC/paritate OK | %s\n",msg);
    if(k>0&&k<CAP-outlen){outlen+=k;frames++;}
}
void decodeAcars(channel_t *ch){
    unsigned char b=ch->outbits;
    switch(ch->Acarsstate){
        case WSYN:
            if(b==0x16||b==0xe9){
                if(b==0xe9)ch->MskS^=2;
                ch->Acarsstate=SYN2;ch->nbits=8;
            }else ch->nbits=1;
            return;
        case SYN2:
            if(b==0x16){ch->Acarsstate=SOH1;ch->nbits=8;}
            else if(b==0xe9){ch->MskS^=2;ch->nbits=8;}
            else reset(ch);
            return;
        case SOH1:
            if(b==0x01){length=0;crc=0;parity_ok=1;ch->Acarsstate=TXT;ch->nbits=8;}
            else reset(ch);
            return;
        case TXT:
            if(length>=240){reset(ch);return;}
            payload[length++]=b;parity_ok&=(__builtin_popcount((unsigned)b)&1);crc=crcbyte(crc,b);
            if(b==0x83||b==0x97)ch->Acarsstate=CRC1;
            ch->nbits=8;return;
        case CRC1:
            crc=crcbyte(crc,b);ch->Acarsstate=CRC2;ch->nbits=8;return;
        case CRC2:
            crc=crcbyte(crc,b);emit();ch->Acarsstate=END;ch->nbits=8;return;
        case END:reset(ch);return;
    }
}
static int decode(const short *p,int n){
    output[0]=0;outlen=0;frames=0;
    channel_t ch={0};reset(&ch);ch.nbits=8;
    if(initMsk(&ch))return -1;
    float samples[4096];ch.dm_buffer=samples;
    for(int pos=0;pos<n;pos+=4096){
        int count=n-pos<4096?n-pos:4096;
        for(int i=0;i<count;i++)samples[i]=p[pos+i]/32768.0f;
        demodMSK(&ch,count);
    }
    free(ch.inb);return frames;
}
#ifdef __ANDROID__
JNIEXPORT jstring JNICALL Java_ro_radioiot_control_NativeAcars_decodePcm(JNIEnv*env,jobject obj,jshortArray pcm) {
    (void)obj;if(!pcm)return NULL;
    int n=(*env)->GetArrayLength(env,pcm);if(n<100||n>4000000)return NULL;
    short *p=(*env)->GetShortArrayElements(env,pcm,NULL);if(!p)return NULL;
    pthread_mutex_lock(&lock);int r=decode(p,n);jstring result=r<0?NULL:(*env)->NewStringUTF(env,output);pthread_mutex_unlock(&lock);
    (*env)->ReleaseShortArrayElements(env,pcm,p,JNI_ABORT);return result;
}
#else
static unsigned char parity(unsigned char b){return b|(((__builtin_popcount((unsigned)b)&1)^1)<<7);}
static void feed(channel_t* ch,unsigned char b){ch->outbits=b;decodeAcars(ch);}
static void makeFrame(unsigned char *a,int *n){
    const char *msg="2.TEST12 A0K1 HELLO RADIOIOT";
    a[(*n)++]=0x16;a[(*n)++]=0x16;a[(*n)++]=1;
    uint16_t c=0;
    for(int i=0;msg[i];i++){unsigned char b=parity(msg[i]);a[(*n)++]=b;c=crcbyte(c,b);}
    a[(*n)++]=0x83;c=crcbyte(c,0x83);a[(*n)++]=c&255;a[(*n)++]=c>>8;a[(*n)++]=0x7f;
}
int main(void){
    unsigned char a[200];int n=0;makeFrame(a,&n);
    channel_t ch={0};reset(&ch);
    for(int i=0;i<n;i++)feed(&ch,a[i]);
    if(frames!=1||!strstr(output,"HELLO RADIOIOT"))return 2;
    frames=0;outlen=0;output[0]=0;a[10]^=1;reset(&ch);
    for(int i=0;i<n;i++)feed(&ch,a[i]);
    if(frames)return 3;
    a[10]^=1;
    puts("ACARS frame CRC + parity rejects corrupted frame: OK");
    // synthesize continuous-phase MSK: one bit per 2400 bps, target +/- I/Q.
    int bits[2000],nb=0;
    for(int i=0;i<180;i++)bits[nb++]=1;
    for(int i=0;i<n;i++)for(int j=0;j<8;j++)bits[nb++]=(a[i]>>j)&1;
    for(int i=0;i<40;i++)bits[nb++]=1;
    int ns=(int)((nb+5)*12500.0/2400.0);
    short *samples=calloc(ns,sizeof(short));
    for(int trial=0;trial<256;trial++){
        int mode=trial%8; double phase=(trial/8%8)*M_PI/4; int shift=trial/64; int prev=1;
        double boundary[2002]={0};
        double freq[2002]={0};
        for(int b=0;b<=nb+1;b++){
            int cur=b<nb?bits[b]:1;int old=b>0&&b-1<nb?bits[b-1]:1;
            int k=mode&1?(cur^old):cur;if(mode&2)k^=(b&1);if(mode&4)k^=1;
            freq[b]=k?1200:2400;
            if(b)boundary[b]=boundary[b-1]+2*M_PI*freq[b-1]/2400.0;
        }
        for(int i=0;i<ns;i++){
            double t=(i+shift)*2400.0/12500.0;int b=(int)t;
            if(b>nb+1)b=nb+1;
            samples[i]=(short)(16000*cos(phase+boundary[b]+2*M_PI*freq[b]*(t-b)/2400.0));
        }
        int r=decode(samples,ns);
        if(r>0&&strstr(output,"HELLO RADIOIOT")){printf("ACARS synthesized MSK audio: OK (mode %d)\n%s",mode,output);free(samples);return 0;}
    }
    free(samples);puts("ACARS synthetic audio did not decode");return 4;
}
#endif
