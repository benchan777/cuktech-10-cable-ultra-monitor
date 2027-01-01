#pragma once
#include "GraphCore.h"
#include <time.h>

// Profile columns are indexed by stable trace slot, not tile order.
static const int cableMap[4][6]={
    {4,7,8,11,16,17},{2,3,4,18,16,8},{5,6,7,19,17,8},{9,10,11,8,4,7}
};
static void cableProfile(KMGraph *g,int page) {
    g->columns=cableMap[page];
}
static int cableUTC(const char *s,int64_t *ms){
    struct tm t={0};int used=0;
    if(sscanf(s,"%4d-%2d-%2dT%2d:%2d:%2d%n",&t.tm_year,&t.tm_mon,&t.tm_mday,&t.tm_hour,&t.tm_min,&t.tm_sec,&used)!=6 || used!=19)return 0;
    t.tm_year-=1900;t.tm_mon--;
    struct tm orig=t;
    time_t sec=timegm(&t);
    if(t.tm_year!=orig.tm_year||t.tm_mon!=orig.tm_mon||t.tm_mday!=orig.tm_mday||t.tm_hour!=orig.tm_hour||t.tm_min!=orig.tm_min||t.tm_sec!=orig.tm_sec)return 0;
    const char *p=s+used;int fraction=0;
    if(*p=='.'){
        ++p;size_t n=strspn(p,"0123456789");
        if(!n||n>9)return 0;
        for(int i=0;i<3;i++)fraction=fraction*10+(i<n?p[i]-'0':0);
        p+=n;
    }
    *ms=sec*1000LL+fraction;
    return !strcmp(p,"Z");
}
static void cablePosition(KMGraph *g, int i){
    KMRow *r=g->rows+i;
    if(i){
        // Give both sides of a compressed join distinct plot coordinates.
        if(r->ms<=g->rows[i-1].ms)r->ms=g->rows[i-1].ms+1;
        int64_t gap=r->ms-g->rows[i-1].ms;
        if(i==1||gap<g->minSpan)g->minSpan=gap;
        if(g->cable[i].value[8]>g->cable[g->selected].value[8])g->selected=i;
    }
}

static int cableNativeRow(KMGraph *g,int i) {
    double *values=g->cable[i].value;
    double ms=values[12]*1000;
    if(!isfinite(ms)||ms<0||ms>9007199254740991.)return 0;
    g->rows[i].ms=llround(ms);
    g->rows[i].gap=values[13]==1;
    cablePosition(g,i);
    g->count++;
    return 1;
}

static int readRecordingProgress(KMGraph *g,const void *bytes,size_t length,int *lineNumber,KMContinue proceed,void *context) {
    const char *names[]={"source","utc","out1_V","out1_A","out1_W","out2_V","out2_A","out2_W","total_W","input_V","input_A","input_W","elapsed_s","interval_status","out1_factor","out2_factor","out1_Wh","out2_Wh","out1_battery_pct","out2_battery_pct"};
    *lineNumber=0;
    if(!length||length>64*1024*1024||memchr(bytes,0,length))return 0;
    char *buffer=malloc(length+1);
    if(!buffer)return 0;
    memcpy(buffer,bytes,length);buffer[length]=0;
    g->text=buffer;
    char *p=buffer;
    if(length>=3&&!memcmp(p,"\xef\xbb\xbf",3))p+=3;
    int header=0,capacity=0;
    int64_t origin=0,previous=-1;
    while(p && *p){
        if(proceed && (*lineNumber % 128)==0 && !proceed(context,p-buffer))goto bad;
        ++*lineNumber;
        char *cell=strsep(&p,"\n");
        if(strlen(cell)>1024)goto bad;
        if(!cell[strspn(cell," \t\r")])continue;
        char *v[20];
        for(int j=0;j<20;j++){
            if(!cell)goto bad;
            v[j]=kmStrip(strsep(&cell,","));
            if(!header&&!j&&!strcasecmp(v[j],"Voltage(V)")){
                kmFree(g);return kmReadProgress(g,bytes,length,lineNumber,proceed,context);
            }
            if(!header && strcasecmp(v[j],names[j]))goto bad;
        }
        if(cell)goto bad;
        if(!header){header=1;continue;}
        int i=g->count;
        if(i>=100000)goto bad;
        if(i==capacity){
            capacity=capacity?capacity*2:256;
            KMRow *rows=realloc(g->rows,capacity*sizeof(*rows));if(!rows)goto bad;g->rows=rows;
            CableRow *data=realloc(g->cable,capacity*sizeof(*data));if(!data)goto bad;g->cable=data;
            CableText *original=realloc(g->original,capacity*sizeof(*original));
            if(!original)goto bad;
            g->original=original;
        }
        CableRow *data=g->cable+i;
        for(int j=2;j<20;j++){
            if(j==13)continue;
            if(!*v[j]&&((j>=9&&j<=12)||j>=18)){data->value[j]=NAN;g->original[i].text[j]="—";continue;}
            if(!*v[j]||strlen(v[j])>32||v[j][strspn(v[j],"+-0123456789.eE")])goto bad;
            char *end;
            double number=strtod(v[j],&end);
            if(*end||!isfinite(number)||fabs(number)>1e20)goto bad;
            data->value[j]=number;g->original[i].text[j]=v[j];
        }
        if(strcmp(v[13],"regular")&&strcmp(v[13],"estimated")&&strcmp(v[13],"excluded")&&strcmp(v[13],"start"))goto bad;
        int64_t utc;
        if(!cableUTC(v[1],&utc))goto bad;
        if(!i)origin=utc;
        double ms=*v[12]?data->value[12]*1000:utc-origin;
        if(ms<0||ms>9007199254740991.)goto bad;
        KMRow *r=g->rows+i;
        data->value[13]=!strcmp(v[13],"estimated")?2:0;
        r->gap=!strcmp(v[13],"excluded");r->ms=llround(ms);
        if(r->ms<previous || (r->ms==previous && !r->gap))goto bad;
        previous=r->ms;
        cablePosition(g,i);
        g->count++;
    }
    if(!g->count)goto bad;
    if(g->count==1)g->minSpan=1;
    cableProfile(g,0);kmReset(g);*lineNumber=0;return 1;
bad:
    kmFree(g);return 0;
}

static inline int readRecording(KMGraph *g,const void *bytes,size_t length,int *lineNumber) {
    return readRecordingProgress(g,bytes,length,lineNumber,NULL,NULL);
}

// A gap belongs to the interval ending at right. Exact endpoints remain inspectable.
static int cableGapAt(const KMGraph *g,double ms) {
    if(!g->cable || g->count<2)return 0;
    int i=kmNearest(g,ms);
    int right=i+(g->rows[i].ms<ms);
    if(right<=0 || right>=g->count)return 0;
    int64_t a=g->rows[right-1].ms,b=g->rows[right].ms;
    if(ms<=a || ms>=b || b-a<=1)return 0;
    return g->rows[right].gap || g->cable[right].value[13]==2 ? right : 0;
}
static double cableEstimatedWh(const KMGraph *g,int right) {
    const double *a=g->cable[right-1].value,*b=g->cable[right].value;
    return (b[16]-a[16])+(b[17]-a[17]);
}

// Visible power statistics are independent of trace smoothing and axis clipping.
typedef struct {
    double low,high,seconds,wh;
    int samples;
} CTWindowPower;
static double ctPower(const KMGraph *g,int i,int page){
    if(!g->cable)return g->rows[i].value[2];
    const int source[]={8,8,4,7,11};
    return g->cable[i].value[source[page]];
}
static CTWindowPower ctWindowPower(const KMGraph *g,int page){
    CTWindowPower s={.low=INFINITY,.high=-INFINITY};
    double lo=g->start,hi=lo+g->span;
    // Include the adjacent samples for partial intervals at both boundaries.
    int first=kmNearest(g,lo),last=kmNearest(g,hi);
    if(first>0)first--;
    if(last+1<g->count)last++;
    for(int i=first;i<=last;i++){
        double t=g->rows[i].ms,p=ctPower(g,i,page);
        if(!isfinite(p))continue;
        if(t>=lo && t<=hi){
            s.samples++;
            s.low=fmin(s.low,p);
            s.high=fmax(s.high,p);
        }
        if(!i || g->rows[i].gap)continue;
        double prev=g->rows[i-1].ms,a=fmax(lo,prev),b=fmin(hi,t);
        if(b<=a)continue;
        double prior=ctPower(g,i-1,page);
        if(!isfinite(prior))continue;
        double slope=(p-prior)/(t-prev);
        double left=prior+(a-prev)*slope,right=prior+(b-prev)*slope;
        s.seconds+=(b-a)/1000;
        s.wh+=(left+right)*(b-a)/7200000;
    }
    return s;
}

// Exclude synthetic one-millisecond separators at compressed joins.
static int ctExclusion(const KMGraph *g,int i){
    return i>0 && i<g->count && g->rows[i].gap && g->rows[i].ms-g->rows[i-1].ms>1;
}
static void ctFrameGap(KMGraph *g,int i){
    if(!ctExclusion(g,i))return;
    double a=g->rows[i-1].ms,b=g->rows[i].ms;
    g->span=fmin(kmFull(g),fmax(30000,2*(b-a)));
    kmMove(g,(a+b-g->span)/2);
    g->selected=i;
}

// Build once per recording/profile. The viewport and trace visibility never
// affect the denominator. Input has no stored Wh column.
typedef struct { double average,peak; } CTEnergyStats;
static CTEnergyStats ctEnergySeries(const KMGraph *g,int page,double *wh){
    double peak=-INFINITY,area=0,duration=0,previous=NAN;
    for(int i=0;i<g->count;i++){
        double p=ctPower(g,i,page);
        if(isfinite(p))peak=fmax(peak,p);
        if(i && !g->rows[i].gap && isfinite(previous) && isfinite(p)){
            double dt=g->rows[i].ms-g->rows[i-1].ms;
            if(dt>0){
                area+=(previous+p)*.5*dt;
                duration+=dt;
            }
        }
        previous=p;
        if(!g->cable)wh[i]=g->rows[i].value[4];
        else if(page==4)wh[i]=area/3600000;
        else {
            const double *v=g->cable[i].value;
            wh[i]=page==1?v[16]+v[17]:v[page+14];
        }
    }
    if(page==4 && !duration)for(int i=0;i<g->count;i++)wh[i]=NAN;
    return (CTEnergyStats){duration?area/duration:NAN,isfinite(peak)?peak:NAN};
}
static double ctEnergyShare(double wh,double total){
    return total>0 && isfinite(total) && isfinite(wh)?wh/total:NAN;
}

// Each displayed Wh trace uses its own final reading, even in Both mode.
static double ctTraceShare(const KMGraph *g,int column){
    return ctEnergyShare(kmValue(g,g->selected,column),kmValue(g,g->count-1,column));
}
