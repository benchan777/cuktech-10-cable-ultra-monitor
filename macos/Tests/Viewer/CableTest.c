#include "Cable.h"
#include "Chart.h"
#include <assert.h>

#define HEADER "source,utc,out1_V,out1_A,out1_W,out2_V,out2_A,out2_W,total_W,input_V,input_A,input_W,elapsed_s,interval_status,out1_factor,out2_factor,out1_Wh,out2_Wh,out1_battery_pct,out2_battery_pct\n"
#define ROW "cable,2026-01-01T00:00:01Z,15,1,15,9,2,18,33,,,,"
static void adaptiveRanges(void){
    KMRow rows[5]={0};
    KMGraph g={.rows=rows,.count=5,.minSpan=1000};
    double amps[]={.05,.05,5,NAN,5};
    for(int i=0;i<5;i++){
        rows[i].ms=1000*i;
        rows[i].value[1]=amps[i];
        rows[i].value[2]=20*amps[i];
        rows[i].value[3]=21;
    }
    kmReset(&g);
    KMGraph shortGraph=g;
    shortGraph.count=3;shortGraph.selected=1;shortGraph.start=500;shortGraph.span=1000;
    kmFollow(&g,&shortGraph,1);
    assert(g.selected==1 && g.start==500 && g.span==1000);
    kmFollow(&g,&shortGraph,0);
    assert(g.selected==4 && g.start==0 && g.span==4000);
    g.selected=0;
    g.span=1000;
    KMChart c=kmViewerChart(&g,6,KMScaleAuto,760,580,2);
    assert(c.axis[1].high-c.axis[1].low>=.2 && c.axis[1].low>=0);
    assert(c.axis[2].high-c.axis[2].low>=2 && c.axis[2].low>=0);
    g.start=2000;g.span=2000;
    c=kmViewerChart(&g,6,KMScaleAuto,760,580,2);
    assert(c.stats[2].mean==100);
    assert(c.axis[1].high-c.axis[1].low>=1);
    assert(c.axis[2].high-c.axis[2].low>=20);
    KMLimits limits[6]={0};
    limits[2]=(KMLimits){99,101};
    kmApplyLimits(&c,&g,limits);
    assert(c.axis[2].low==99 && c.axis[2].high==101);
    c=kmViewerChart(&g,4,KMScaleFit,760,580,2);
    assert(c.axis[2].high-c.axis[2].low<20);
    c=kmViewerChart(&g,6,KMScaleZero,760,580,2);
    assert(c.axis[1].low==0 && c.axis[2].low==0);
    for(int i=0;i<5;i++)rows[i].value[0]=20;
    c=kmViewerChart(&g,9,KMScaleAuto,760,580,1);
    assert(c.axis[0].low==c.axis[3].low && c.axis[0].high==c.axis[3].high);
    assert(c.axis[0].high-c.axis[0].low>=4.2);
}

static int cancelParse(void *context,size_t offset){
    *(size_t *)context=offset;
    return offset==0;
}
static void checkCancel(const char *header,const char *format){
    KMGraph g={0};int line=0;size_t offset=0;
    char data[32768];size_t length=snprintf(data,sizeof(data),"%s",header);
    for(int i=0;i<200;i++)length+=snprintf(data+length,sizeof(data)-length,format,i);
    assert(!readRecordingProgress(&g,data,length,&line,cancelParse,&offset));
    assert(offset>0 && line==128 && !g.text && !g.rows && !g.original && !g.cable);
}
static void inspectIntervals(void){
    KMRow samples[5]={0};
    CableRow values[5]={0};
    KMGraph g={.rows=samples,.cable=values};
    double seconds[]={0,2,7,8,8};
    values[2].value[13]=2;
    values[2].value[16]=.01;
    values[2].value[17]=.02;
    values[3].value[13]=values[4].value[13]=1;
    for(int i=0;i<5;i++){
        values[i].value[12]=seconds[i];
        assert(cableNativeRow(&g,i));
    }
    assert(!cableGapAt(&g,1000) && !cableGapAt(&g,2000));
    assert(cableGapAt(&g,3000)==2 && !samples[2].gap);
    assert(fabs(cableEstimatedWh(&g,2)-.03)<1e-9);
    assert(!cableGapAt(&g,7000) && cableGapAt(&g,7100)==3 && samples[3].gap);
    assert(!cableGapAt(&g,8000.5) && !ctExclusion(&g,4));
}

static void rangeStatistics(void){
    KMRow rows[6]={0};
    CableRow data[6]={0};
    KMGraph g={.rows=rows,.cable=data};
    double times[]={0,1,5,55,56,57};
    double watts[]={0,10,20,30,40,50};
    for(int i=0;i<6;i++){
        double *v=data[i].value;
        v[12]=times[i]; v[13]=i==2?2:i==3 || i==5?1:0;
        v[4]=watts[i]*.75; v[7]=watts[i]*.25; v[8]=watts[i];
        v[11]=i==1?NAN:60;
        assert(cableNativeRow(&g,i));
    }
    kmReset(&g);
    CTWindowPower all=ctWindowPower(&g,1);
    assert(all.samples==6 && all.low==0 && all.high==50);
    assert(all.seconds==6 && fabs(3600*all.wh-100)<1e-9);
    assert(fabs(ctWindowPower(&g,2).wh+ctWindowPower(&g,3).wh-all.wh)<1e-10);
    assert(ctWindowPower(&g,4).seconds==1);
    g.start=500; g.span=2500;
    CTWindowPower cut=ctWindowPower(&g,1);
    assert(cut.low==10 && cut.high==10 && cut.samples==1 && cut.seconds==2.5);
    assert(fabs(cut.wh*3600-28.75)<1e-9);
    g.start=5000; g.span=50000;
    assert(ctWindowPower(&g,1).seconds==0);
    assert(ctExclusion(&g,3) && ctExclusion(&g,5) && !ctExclusion(&g,2));
    for(int i=3;i<=5;i+=2){
        ctFrameGap(&g,i);
        assert(g.start<=rows[i-1].ms && g.start+g.span>=rows[i].ms);
        assert(g.selected==i && cableGapAt(&g,(rows[i-1].ms+rows[i].ms)*.5)==i);
    }
    assert(g.span==30000);
    g.count=1;kmReset(&g);
    assert(ctWindowPower(&g,1).samples==1 && ctWindowPower(&g,1).seconds==0);
    puts("PASS • visible power statistics, partial intervals, missing input and gap navigation");
}

int main(void){
    {
        KMRow samples[4]={{0}};
        CableRow cable[4]={{0}};
        KMGraph graph={.count=4,.rows=samples,.cable=cable};
        double wh[4];
        for(int i=0;i<4;i++){
            samples[i].ms=i*3000;
            cable[i].value[11]=12;
        }
        samples[2].gap=1;
        cable[3].value[11]=NAN;
        cable[1].value[16]=44.957818;
        cable[3].value[16]=72.641208;
        cable[3].value[17]=2;
        ctEnergySeries(&graph,2,wh);
        assert(fabs(ctEnergyShare(wh[1],wh[3])*100-61.89024)<1e-5);
        assert(isnan(ctEnergyShare(0,0)));
        ctEnergySeries(&graph,1,wh);
        assert(wh[3]==72.641208+2);
        ctEnergySeries(&graph,3,wh);
        assert(wh[3]==2);
        graph.selected=1;
        graph.span=3000;
        cableProfile(&graph,0);
        assert(fabs(ctTraceShare(&graph,4)*100-61.89024)<1e-5);
        assert(ctTraceShare(&graph,5)==0);
        cable[1].value[17]=1;
        cableProfile(&graph,2);
        assert(ctTraceShare(&graph,4)==.5);
        cable[3].value[17]=0;
        assert(isnan(ctTraceShare(&graph,4)));
        CTEnergyStats stats=ctEnergySeries(&graph,4,wh);
        assert(stats.average==12 && stats.peak==12 && wh[3]==.01 && wh[1]==wh[3]);
    }
    rangeStatistics();
    inspectIntervals();
    checkCancel(HEADER,ROW "%d,regular,1,1,0,0,,\n");
    checkCancel("Voltage(V),Current(A),Power(W),Resistance(R),Energy(Wh),Capacity(Ah),Time(ms)\n","1,1,1,1,1,1,%d\n");
    puts("CSV cancellation releases partially parsed Cuktech and KM003C graphs.");
    adaptiveRanges();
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
        for(int i=0;i<3;i++)for(int j=0;j<6;j++){
            double a=kmValue(&native,i,j),b=kmValue(&g,i,j);
            assert((isnan(a)&&isnan(b))||a==b);
        }
    }
    cableProfile(&g,0);
    kmFree(&native);
    kmZoom(&g,2,.25);
    assert(g.start==875 && g.span==3500);
    cableProfile(&g,1);
    assert(kmValue(&g,1,3)==62 && !strcmp(g.original[1].text[g.columns[4]],"0.000300"));
    cableProfile(&g,2);
    assert(isnan(kmValue(&g,1,3)) && kmValue(&g,1,2)==18);
    cableProfile(&g,3);
    assert(isnan(kmValue(&g,1,0)) && kmValue(&g,0,0)==20);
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
    for(int page=1;page<=4;page++)for(unsigned mask=1;mask<=KM_ALL;mask++){
        KMChart chart=kmViewerChart(&dip,mask,0,760,580,page);
        KMChart axes=kmAxisLabels(chart,kmWatts(page));
        int watts=0,first=-1;
        for(int col=0;col<6;col++)if((mask&kmWatts(page))&(1u<<col)){
            if(first<0)first=col;
            watts++;
            assert(chart.axis[first].low==chart.axis[col].low && chart.axis[first].high==chart.axis[col].high);
        }
        assert(axes.count==chart.count-(watts?watts-1:0));
    }
    KMChart both=kmViewerChart(&dip,7,0,760,580,1);
    assert(both.clipped==1 && both.axis[0].focus.below==1 && both.axis[2].focus.below==1);
    assert(kmViewerChart(&dip,7,1,760,580,1).clipped==0);
    KMRow data[5]={0};
    KMGraph idle={.rows=data,.count=5,.minSpan=1000};
    for(int i=0;i<5;i++){data[i].ms=1000*i;data[i].value[5]=20;data[i].value[3]=NAN;}
    kmReset(&idle);
    assert(kmIdleOutput(&idle,3,KM_DEFAULT) && !kmIdleOutput(&idle,3,KM_ALL));
    for(int i=0;i<5;i++)data[i].value[5]=0;
    assert(kmIdleOutput(&idle,1,7));
    data[1].value[1]=.002;
    assert(kmInitialTraces(kmActivePorts(&idle))==34);
    data[4].value[0]=2;
    assert(kmInitialTraces(kmActivePorts(&idle))==7);
    assert(kmInitialTraces(1)==17);
    assert(kmInputTraces(0)==5 && kmInputTraces(1)==21 && kmInputTraces(2)==37 && kmInputTraces(3)==53);
    assert(kmQuiet(&idle,0,0,3) && !kmQuiet(&idle,0,4,3));
    KMChart nav=kmViewerChart(&dip,7,KMScaleNavigator,760,1200,2);
    assert(nav.divisions<=9 && nav.axis[0].low<=.003 && nav.axis[0].high>=14.905);
    assert(nav.axis[2].high-nav.axis[2].low>=2 && nav.axis[1].high-nav.axis[1].low>=.2);
    for(int i=0;i<5;i++)data[i].value[5]=20;
    data[4].value[0]=0;
    assert(kmIdleOutput(&idle,3,1|4|16) && !kmIdleOutput(&idle,3,2));
    data[1].value[1]=0;
    data[1].value[2]=.00001;
    assert(kmIdleOutput(&idle,3,KM_DEFAULT));
    data[1].value[2]=0;
    KMChart automatic=kmViewerChart(&dip,7,KMScaleAuto,760,580,2);
    assert(automatic.axis[0].high-automatic.axis[0].low>=.5);
    assert(automatic.clipped==1);
    KMChart fit=kmViewerChart(&dip,7,KMScaleFit,760,580,2);
    assert(fit.axis[0].low<=.003 && fit.axis[0].high>=14.905);
    KMChart zero=kmViewerChart(&dip,KM_ALL,KMScaleZero,760,580,4);
    for(int col=0;col<6;col++)assert(zero.axis[col].low==0);
    assert(zero.axis[2].high==zero.axis[4].high && zero.axis[2].high>=14.905);
    assert(kmDuplicateOutput(&dip,1,7)==0 && kmPlotMask(1,7,0)==3);
    assert(kmDuplicateOutput(&dip,1,6)==1 && kmDuplicateOutput(&dip,1,4)==-1);
    assert(kmDuplicateOutput(&dip,0,7)==-1);
    rows[50].value[2]=NAN;
    assert(kmDuplicateOutput(&dip,1,7)==-1);
    rows[50].value[2]=rows[50].value[0];
    assert(kmDuplicateOutput(&idle,3,KM_ALL)==-1);
    data[2].value[2]=10;
    assert(!kmIdleOutput(&idle,2,KM_DEFAULT));
    assert(kmSmooth(&idle,2,2)==2 && data[2].value[2]==10);
    data[3].gap=1;
    assert(kmSmooth(&idle,3,2)==0 && kmSmooth(&idle,2,2)==10./3);
    data[1].value[2]=NAN;
    assert(kmSmooth(&idle,2,2)==10 && isnan(kmSmooth(&idle,1,2)));
    kmZoom(&dip,2,.25);
    assert(dip.start==12500 && dip.span==50000 && kmAt(&dip,.25)==25);
    for(int i=0;i<2;i++){
        kmMove(&dip,i?999999:-1);
        KMVisibleTimes t=kmVisibleTimes(&dip);
        assert(t.start+t.width==t.end && t.start==i*50);
    }
    puts("Cable profiles, exact values, gaps, zoom and time validation passed.");
}
