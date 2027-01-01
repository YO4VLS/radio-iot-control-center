#include <fstream>
#include <sstream>
#include <iostream>
#include <cassert>
#include "itm.h"

vector<double> row(istream &file) {
    string line;
    getline(file,line);
    replace(line.begin(),line.end(),',',' ');
    istringstream input(line);
    vector<double> out;
    double v;
    while(input >> v) out.push_back(v);
    return out;
}

int main() {
    ifstream cases("upstream/p2p.csv"), terrain("upstream/pfls.csv");
    row(cases);
    for(int i=0;i<5;i++) {
        auto x=row(cases), p=row(terrain);
        assert(x.size()==13 && p.size()>=4 && p[0]+3==p.size() && p[1]>0);
        long warnings=0;
        double db=0;
        auto evaluate = [&](double mhz) {
            return ITM_P2P_TLS(x[0],x[1],p.data(),x[7],x[4],mhz,x[6],x[2],x[3],
                               x[11],x[8],x[9],x[10],&db,&warnings);
        };
        int code=evaluate(x[5]);
        const long flags[] = {0,1024,0,0,1536};
        assert(warnings==flags[i] && code==(flags[i]!=0));
        cout << i+1 << " rc=" << code << " flags=" << warnings << " dB=" << db << " expected=" << x[12] << endl;
        assert((code==0 || code==1) && abs(db-x[12])<=0.1);
        assert(evaluate(1)==1009);
    }
}
