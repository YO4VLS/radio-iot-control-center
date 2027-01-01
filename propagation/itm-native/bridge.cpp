#include <jni.h>
#include <cmath>
#include <mutex>
#include <array>
#include <vector>
#include "itm.h"

extern "C" JNIEXPORT jdoubleArray JNICALL
Java_ro_radioiot_propagation_itm_Itm_tls(JNIEnv* env, jobject, jdoubleArray settings, jdoubleArray profile) {
    auto invalid = [&]() -> jdoubleArray {
        env->ThrowNew(env->FindClass("java/lang/IllegalArgumentException"), "Invalid TLS/PFL");
        return nullptr;
    };
    if (!settings || !profile || env->GetArrayLength(settings)!=12) return invalid();
    const int size=env->GetArrayLength(profile);
    if (size<5 || size>10003) return invalid();
    std::array<double,12> x{};
    std::vector<double> p(size);
    env->GetDoubleArrayRegion(settings,0,12,x.data());
    if (env->ExceptionCheck()) return nullptr;
    env->GetDoubleArrayRegion(profile,0,size,p.data());
    if (env->ExceptionCheck()) return nullptr;
    for (double v:x) if (!std::isfinite(v) || std::abs(v)>1e8) return invalid();
    for (int k:{6,7,11}) if (std::trunc(x[k])!=x[k]) return invalid();
    if (p[0]!=size-3 || !std::isfinite(p[1]) || p[1]*p[0]<=1000 || p[1]*p[0]>2000000) return invalid();
    for (int i=2;i<size;i++)
        if (!std::isfinite(p[i]) || p[i]<-1000 || p[i]>10000) return invalid();
    static std::mutex gate;
    long flags=0;
    double db=0;
    int code;
    {
        std::lock_guard<std::mutex> lock(gate);
        code=ITM_P2P_TLS(x[0],x[1],p.data(),x[7],x[4],x[5],x[6],x[2],x[3],x[11],
                         x[8],x[9],x[10],&db,&flags);
    }
    if ((code==0 || code==1) && !std::isfinite(db)) code=-1;
    const double values[]={double(code),double(flags),db};
    auto out=env->NewDoubleArray(3);
    if (out) env->SetDoubleArrayRegion(out,0,3,values);
    return out;
}
