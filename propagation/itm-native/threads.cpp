// The model must give the same results from several threads, without a data race (run under ThreadSanitizer).
#include <cassert>
#include <iostream>
#include <thread>
#include "itm.h"
static double loss(int i) {
    const int n=12+i%600;
    vector<double> p(n+3);
    p[0]=n; p[1]=90;
    for(int k=0;k<=n;k++) p[2+k]=100+80*sin(k*.05+i%97)+15*sin(k*.7);
    double db=0; long flags=0;
    const int code=ITM_P2P_TLS(30,2,p.data(),5,301,438,1,15,.008,12,50,50,50,&db,&flags);
    return code<2 ? db+1000.0*flags : -code;
}
int main() {
    const int count=4000;
    vector<double> one(count), many(count);
    for(int i=0;i<count;i++) one[i]=loss(i);
    vector<std::thread> workers;
    for(int w=0;w<4;w++) workers.emplace_back([&,w]{ for(int i=w;i<count;i+=4) many[i]=loss(i); });
    for(auto& w:workers) w.join();
    for(int i=0;i<count;i++) assert(one[i]==many[i]);
    std::cout << "threads identical " << count << std::endl;
}
