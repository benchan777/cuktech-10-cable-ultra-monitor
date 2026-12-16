#include "Cable.h"
#include "Chart.h"
#include <assert.h>

#define HEADER "source,utc,out1_V,out1_A,out1_W,out2_V,out2_A,out2_W,total_W,input_V,input_A,input_W,elapsed_s,interval_status,out1_factor,out2_factor,out1_Wh,out2_Wh,out1_battery_pct,out2_battery_pct\n"
#define ROW "cable,2026-01-01T00:00:01Z,15,1,15,9,2,18,33,,,,"
int main(void){
    KMGraph g={0};int line;
    const char *csv=HEADER
        "cable,2026-01-01T00:00:00Z,0,0,0,0,0,0,0,20,0,0,0,start,1,1,0,0,,\n"
        ROW "1,regular,1,1,0.000300,0.005,62,\n"
        ROW "7,excluded,1,1,0.000300,0.005,,\n";
    assert(readRecording(&g,csv,strlen(csv),&line));
    assert(g.count==3 && g.selected==1 && g.rows[2].gap && kmNearest(&g,4000)==1);
    KMGraph native={0};
    native.rows=calloc(3,sizeof(KMRow));
    native.cable=calloc(3,sizeof(CableRow));
    for(int i=0;i<3;i++){
        memcpy(native.cable[i].value,g.cable[i].value,sizeof(native.cable[i].value));
        native.cable[i].value[13]=g.rows[i].gap;
        assert(cableNativeRow(&native,i));
        assert(native.rows[i].ms==g.rows[i].ms && native.rows[i].gap==g.rows[i].gap);
    }
    assert(native.minSpan==g.minSpan && native.selected==g.selected);
    for(int page=0;page<4;page++){
        cableProfile(&native,page);
        cableProfile(&g,page);
        for(int i=0;i<3;i++)assert(!memcmp(native.rows[i].value,g.rows[i].value,sizeof(g.rows[i].value)));
    }
    cableProfile(&g,0);
    kmFree(&native);
    kmZoom(&g,2,.25);
    assert(g.start==875 && g.span==3500);
    cableProfile(&g,1);
    assert(g.rows[1].value[3]==62 && !strcmp(g.rows[1].raw[4],"0.000300"));
    cableProfile(&g,2);
    assert(isnan(g.rows[1].value[3]) && g.rows[1].value[2]==18);
    cableProfile(&g,3);
    assert(isnan(g.rows[1].value[0]) && g.rows[0].value[0]==20);
    assert(g.start==875 && g.selected==1);
    kmFree(&g);
    csv=HEADER ROW "0,start,1,1,0,0,,\n" ROW "0,excluded,1,1,0,0,,\n" ROW "1,regular,1,1,0,0,,\n";
    assert(readRecording(&g,csv,strlen(csv),&line));
    assert(g.rows[1].gap && g.rows[1].ms==1 && g.rows[2].ms==1000);
    kmFree(&g);
    csv=HEADER ROW "0,start,1,1,0,0,,\n" ROW "0,regular,1,1,0,0,,\n";
    assert(!readRecording(&g,csv,strlen(csv),&line));
    csv=HEADER ROW "2,start,1,1,0,0,,\n" ROW "1,regular,1,1,0,0,,\n";
    assert(!readRecording(&g,csv,strlen(csv),&line) && line==3);
    assert(!g.rows && !g.cable);
    KMRow rows[101]={0};
    KMGraph dip={.rows=rows,.count=101,.minSpan=1000};
    for(int i=0;i<=100;i++){
        rows[i].ms=i*1000;
        for(int k=0;k<3;k++)rows[i].value[k]=i==27?.003:14.900+(i%6)*.001;
    }
    kmReset(&dip);
    KMChart focus=kmChart(&dip,7,0,760,580);
    assert(focus.clipped==1 && focus.axis[0].high-focus.axis[0].low<.02);
    assert(kmOutside(focus.axis[0],.003)<0);
    assert(kmChart(&dip,7,1,760,580).axis[0].low<=.003);
    kmZoom(&dip,2,.25);
    assert(dip.start==12500 && dip.span==50000 && kmAt(&dip,.25)==25);
    for(int i=0;i<2;i++){
        kmMove(&dip,i?999999:-1);
        KMVisibleTimes t=kmVisibleTimes(&dip);
        assert(t.start+t.width==t.end && t.start==i*50);
    }
    puts("Cable profiles, exact values, gaps, zoom and time validation passed.");
}
