#include <assert.h>
#include "GraphCore.h"
#define HEADER "Voltage(V),Current(A),Power(W),Resistance(R),Energy(Wh),Capacity(Ah),Time(ms)\r\n"
#define LINE "11.901,1.934,23.0165,6.15357,0.031972,0.002686,"
static KMGraph load(const char *s) {
    KMGraph g={0};int line;
    assert(kmRead(&g,s,strlen(s),&line));assert(line==0);
    return g;
}
static void reject(const char *s){
    int line;KMGraph g={0};assert(!kmRead(&g,s,strlen(s),&line));
    assert(!g.text && !g.rows);
}
static void exercise(KMGraph *g) {
    for(int i=0;i<50000;i++){
        double anchor=rand()/(double)RAND_MAX;
        if(i%3==0)kmZoom(g,exp(anchor*3-1.4),anchor);
        else if(i%3==1)kmMove(g,g->start+g->span*(anchor-.5)*3);
        else g->selected=kmAt(g,anchor);
        KMVisibleTimes times=kmVisibleTimes(g);
        assert(times.start>=kmSeconds(g->rows[0].ms) && times.end<=kmSeconds(g->rows[g->count-1].ms));
        assert(times.end-times.start==times.width);
        assert(g->span>=g->minSpan && g->span<=kmFull(g));
        assert(g->selected>=0 && g->selected<g->count);
        int l=kmAt(g,0),r=kmAt(g,1);
        assert(l<=g->selected && r>=g->selected);
        assert(kmFraction(g,l)>=-.00001 && kmFraction(g,r)<=1.00001);
        assert(kmAt(g,kmFraction(g,g->selected))==g->selected);
    }
}
int main(int argc,char **argv) {
    assert(argc==2 || argc==3);
    const int64_t times[]={0,1,7500,59999,60000,274000,4131025,90000000};
    const char *labels[]={"0s","0s","8s","1m 0s","1m 0s","4m 34s","1h 8m 51s","25h 0m 0s"};
    char duration[48];
    for(int i=0;i<8;i++){
        kmFormatDuration(kmSeconds(times[i]),duration);
        assert(!strcmp(duration,labels[i]));
    }
    KMGraph uneven=load(HEADER LINE "3000\n" LINE "4000\n" LINE "5700\n" LINE "11001\n");
    KMVisibleTimes range=kmVisibleTimes(&uneven);
    assert(range.start==3 && range.end==11 && range.width==8);
    kmZoom(&uneven,2,.5);range=kmVisibleTimes(&uneven);
    assert(range.start==5 && range.end==9 && range.width==4);
    kmMove(&uneven,3000);range=kmVisibleTimes(&uneven);
    assert(range.start==3 && range.end==7 && range.width==4);
    uneven.start=4900;uneven.span=3500;range=kmVisibleTimes(&uneven);
    assert(kmTickSeconds(range,0,2)==5 && kmTickSeconds(range,1,2)==7 && kmTickSeconds(range,2,2)==9);
    kmMove(&uneven,7501);range=kmVisibleTimes(&uneven);
    assert(range.start==7 && range.end==11 && range.width==4);
    kmReset(&uneven);assert(kmVisibleTimes(&uneven).width==8);
    kmFree(&uneven);
    puts("Elapsed time and visible span passed for fractional seconds, gaps, zoom, pan and reset.");
    if(argc==3){
        FILE *a=fopen(argv[2],"r");assert(a);
        char *csv=calloc(1,1000000);
        assert(fread(csv,1,999999,a)>0);fclose(a);
        KMGraph log=load(csv);free(csv);
        KMScale volts=kmScale(&log,0,0,log.count-1);
        assert(log.count==4376 && volts.low==14.666 && volts.high==14.692);
        assert(volts.below==3 && volts.above==0);
        assert(log.rows[kmAt(&log,1)].value[0]==0.003);
        assert(kmScale(&log,0,4372,4375).low==0.003);
        assert(kmScale(&log,4,0,4375).below==0);
        kmFree(&log);
        puts("A04 focused range, full-scale final sample and zoom on the last four readings passed.");
    }
    FILE *f=fopen(argv[1],"r");assert(f);
    char fixture[65536]={0};assert(fread(fixture,1,sizeof(fixture)-1,f)>0);fclose(f);
    KMGraph g=load(fixture);
    assert(g.count==140 && g.rows[139].ms==695000);
    // With both directions shown as magnitudes, only the initial zero
    // falls outside the cluster of readings around 23 W.
    KMScale watts=kmScale(&g,2,0,g.count-1);
    assert(watts.below==1 && watts.above==0 && watts.low==23.0165);
    assert(g.rows[0].value[2]==0 && kmScale(&g,2,0,3).low==0);
    assert(kmAt(&g,0)==0 && kmAt(&g,1)==139 && kmAt(&g,.5)==69);
    assert(kmNearest(&g,14250)==3 && g.rows[3].value[1]==1.934 && !strcmp(g.rows[3].raw[1],"1.934"));
    const char *expected[]={"11.901","1.934","23.0165","6.15357","0.031972","0.002686"};
    for(int i=0;i<6;i++)assert(!strcmp(g.rows[1].raw[i],expected[i]));
    for(int i=0;i<g.count;i++)assert(g.rows[g.selected].value[2]>=g.rows[i].value[2]);
    kmZoom(&g,2,.25);assert(g.span==347500 && g.start==86875);
    kmMove(&g,0);assert(g.start==0);kmReset(&g);
    exercise(&g);kmFree(&g);
    g=load("\xef\xbb\xbf" HEADER "\"5.000\",1,5,5,0,0,0");
    assert(g.count==1 && kmVisibleTimes(&g).width==0 && !strcmp(g.rows[0].raw[0],"5.000"));
    exercise(&g);kmFree(&g);
    g=load(HEADER LINE "0\n" LINE "1\n" LINE "100\n" LINE "300\n" LINE "2000\n");
    assert(kmNearest(&g,199)==2 && kmNearest(&g,201)==3);
    exercise(&g);kmFree(&g);
    g=load(HEADER "5,1,5,5,0,0,0\n-5.000,-1.20,-6,-4.167,-5.0e-3,-0.000000,1000");
    assert(g.selected==1 && g.rows[1].ms==1000);
    const char *magnitudes[]={"5.000","1.20","6","4.167","5.0e-3","0.000000"};
    for(int j=0;j<6;j++){
        assert(!signbit(g.rows[1].value[j]));
        assert(!strcmp(g.rows[1].raw[j],magnitudes[j]));
    }
    kmFree(&g);
    reject(HEADER "-5,--1,5,5,0,0,0");
    reject("");reject("not,a,csv");reject(HEADER);
    reject(HEADER LINE "0\n" LINE "0");reject(HEADER LINE "1\n" LINE "0");
    reject(HEADER "0,1,NaN,1,1,1,0");reject(HEADER "1,2,3");
    reject(HEADER LINE "-1");reject(HEADER LINE "1.2");
    char *large=malloc(6000000);assert(large);char *p=large;
    p+=sprintf(p,HEADER);
    for(int i=0;i<KM_MAX_ROWS;i++)p+=sprintf(p,LINE "%lld\r\n",120000LL*i);
    g=load(large);assert(g.count==KM_MAX_ROWS && kmFull(&g)==7864080000.0);
    kmZoom(&g,1000000,1);assert(kmAt(&g,0)==65533 && kmAt(&g,1)==65534);
    exercise(&g);kmFree(&g);
    sprintf(p,LINE "9000000000\n");reject(large);free(large);
    puts("CSV parser, precision, peak, hover, zoom, pan, gaps and 65,535 samples passed.");
}
