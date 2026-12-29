/* SPDX-License-Identifier: GPL-3.0-or-later
 * Host test: gcc -Wall -Wextra -fsanitize=thread -pthread iq_ring_test.c -o t && ./t */
#include <stdio.h>
#include <unistd.h>
#include "../iq_ring.h"
#define CHECK(x) do{if(!(x)){fprintf(stderr,"FAIL line %d: %s\n",__LINE__,#x);exit(1);}}while(0)
enum{BLOCKS=4000,SIZE=1000};
static iq_ring q;
static void fill(unsigned char *b,long long at,int n){for(int i=0;i<n;i++)b[i]=(unsigned char)((at+i)*131>>3);}
static void *producer(void *slow){
    unsigned char b[SIZE];for(int i=0;i<BLOCKS;i++){fill(b,(long long)i*SIZE,SIZE);iq_ring_push(&q,b,SIZE);if(slow&&i%8==0)usleep(200);}
    iq_ring_end(&q,-7);return NULL;
}
int main(void){
    unsigned char b[4096],want[4096];
    /* Wrap around with uneven reads keeps every byte in order. */
    CHECK(iq_ring_init(&q,4096)==0);long long in=0,out=0;
    for(int i=0;i<5000;i++){int n=(i*37)%900+1;fill(b,in,n);iq_ring_push(&q,b,(size_t)n);in+=n;
        while(q.used>1500||(i==4999&&q.used)){int k=iq_ring_pop(&q,b,(size_t)((i*13)%1100+1),10);CHECK(k>0);fill(want,out,k);CHECK(!memcmp(b,want,(size_t)k));out+=k;}}
    CHECK(in==out&&q.lost==0&&q.total==in);
    /* Too late: the old data goes, is counted, and the newest block is whole. */
    fill(b,0,4000);iq_ring_push(&q,b,4000);fill(b,9000,200);iq_ring_push(&q,b,200);CHECK(q.lost==4000&&q.used==200);
    CHECK(iq_ring_pop(&q,b,4096,10)==200);fill(want,9000,200);CHECK(!memcmp(b,want,200));
    /* A move of the receiver is not a loss. */
    iq_ring_push(&q,b,100);iq_ring_clear(&q);CHECK(q.used==0&&q.lost==4000);
    CHECK(iq_ring_pop(&q,b,10,20)==0);
    iq_ring_push(&q,b,10);iq_ring_end(&q,-4);CHECK(iq_ring_pop(&q,b,100,20)==10&&iq_ring_pop(&q,b,100,20)==-1&&q.code==-4);
    iq_ring_free(&q);iq_ring_free(&q);
    /* Two threads: nothing disappears without being counted, and what is read is a run of the original. */
    for(int late=0;late<2;late++){
        CHECK(iq_ring_init(&q,late?8192:BLOCKS*SIZE)==0);pthread_t t;CHECK(!pthread_create(&t,NULL,producer,late?NULL:(void*)1));
        long long got=0;int k;while((k=iq_ring_pop(&q,b,sizeof b,2000))>=0){CHECK(k>0);got+=k;if(!late){fill(want,got-k,k);CHECK(!memcmp(b,want,(size_t)k));}else if(got<200000)usleep(100);}
        pthread_join(t,NULL);CHECK(got+q.lost==(long long)BLOCKS*SIZE&&q.code==-7);if(!late)CHECK(q.lost==0);else printf("late reader: %lld read, %lld counted as lost\n",got,q.lost);
        iq_ring_free(&q);
    }
    puts("PASS: IQ ring order, overflow accounting, end and threads");return 0;
}
