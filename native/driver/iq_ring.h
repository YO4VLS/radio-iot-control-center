/* SPDX-License-Identifier: GPL-3.0-or-later
 * Bytes between the thread that serves the USB transfers and the thread that reads.
 * The producer never waits. When the reader is too late everything old is thrown away and counted,
 * so that the gap is exactly at the place where the next read begins.
 */
#ifndef IQ_RING_H
#define IQ_RING_H
#include <errno.h>
#include <pthread.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

typedef struct {
    unsigned char *data;
    size_t size, head, used;
    long long lost, total;
    int ended, code;
    pthread_mutex_t lock;
    pthread_cond_t ready;
} iq_ring;

static inline int iq_ring_init(iq_ring *q,size_t size){
    memset(q,0,sizeof(*q));q->data=malloc(size);if(!q->data)return -ENOMEM;q->size=size;
    pthread_condattr_t a;pthread_condattr_init(&a);pthread_condattr_setclock(&a,CLOCK_MONOTONIC);
    pthread_mutex_init(&q->lock,NULL);pthread_cond_init(&q->ready,&a);pthread_condattr_destroy(&a);return 0;
}
static inline void iq_ring_free(iq_ring *q){
    if(!q->data)return;
    pthread_mutex_destroy(&q->lock);pthread_cond_destroy(&q->ready);free(q->data);q->data=NULL;
}
static inline void iq_ring_push(iq_ring *q,const unsigned char *b,size_t n){
    pthread_mutex_lock(&q->lock);q->total+=(long long)n;
    if(n>q->size){q->lost+=(long long)n;n=0;}
    if(n>q->size-q->used){q->lost+=(long long)q->used;q->used=0;}
    size_t at=(q->head+q->used)%q->size,first=n<q->size-at?n:q->size-at;
    memcpy(q->data+at,b,first);memcpy(q->data,b+first,n-first);q->used+=n;
    pthread_cond_signal(&q->ready);pthread_mutex_unlock(&q->lock);
}
/* No more data will come; what is already here can still be read. */
static inline void iq_ring_end(iq_ring *q,int code){
    pthread_mutex_lock(&q->lock);q->ended=1;q->code=code;pthread_cond_broadcast(&q->ready);pthread_mutex_unlock(&q->lock);
}
/* Samples of another frequency; the owner moved the receiver, so they do not count as lost. */
static inline void iq_ring_clear(iq_ring *q){pthread_mutex_lock(&q->lock);q->used=0;pthread_mutex_unlock(&q->lock);}
/* Bytes read, 0 when nothing came in time, -1 when the stream ended and is empty. */
static inline int iq_ring_pop(iq_ring *q,unsigned char *b,size_t n,unsigned timeout_ms){
    struct timespec t;clock_gettime(CLOCK_MONOTONIC,&t);
    t.tv_sec+=timeout_ms/1000;t.tv_nsec+=(long)(timeout_ms%1000)*1000000L;if(t.tv_nsec>=1000000000L){t.tv_sec++;t.tv_nsec-=1000000000L;}
    pthread_mutex_lock(&q->lock);
    while(!q->used&&!q->ended)if(pthread_cond_timedwait(&q->ready,&q->lock,&t)==ETIMEDOUT)break;
    if(n>q->used)n=q->used;
    size_t first=n<q->size-q->head?n:q->size-q->head;
    memcpy(b,q->data+q->head,first);memcpy(b+first,q->data,n-first);
    q->head=(q->head+n)%q->size;q->used-=n;
    int result=n?(int)n:q->ended?-1:0;
    pthread_mutex_unlock(&q->lock);return result;
}
static inline long long iq_ring_lost(iq_ring *q){pthread_mutex_lock(&q->lock);long long v=q->lost;pthread_mutex_unlock(&q->lock);return v;}
#endif
