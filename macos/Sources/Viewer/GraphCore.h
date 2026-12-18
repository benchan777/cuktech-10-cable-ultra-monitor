// The plot and the readout use the same sample index. Keep the original
// strings, including decimal precision, separately from rendering values.
#pragma once
#include <math.h>
#include <stdint.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <stdio.h>
#include <errno.h>

enum { KM_MAX_ROWS=65535, KM_MAX_BYTES=16*1024*1024 };
typedef struct {
    char *raw[6];
    double value[6];
    int64_t ms;
    int gap;
} KMRow;
typedef struct { double value[20]; } CableRow;
typedef struct { char *text[20]; } CableText;
typedef struct {
    char *text;
    KMRow *rows;
    int count,selected;
    CableRow *cable;
    CableText *original; // Only CSV imports need source strings.
    const int *columns;
    double start,span,minSpan;
} KMGraph;

static inline double kmValue(const KMGraph *g,int i,int col) {
    return g->columns ? g->cable[i].value[g->columns[col]] : g->rows[i].value[col];
}
static void kmFree(KMGraph *g) {
    free(g->original); free(g->text); free(g->rows); free(g->cable); *g=(KMGraph){0};
}
static double kmFull(const KMGraph *g) {
    return fmax(1,g->rows[g->count-1].ms-g->rows[0].ms);
}
// Round only display values. A stable width keeps the labels consistent
// during pans, even if the plot edges land between samples.
typedef struct { int64_t start,end,width; } KMVisibleTimes;
static inline int64_t kmSeconds(int64_t ms) {return (ms+500)/1000;}
static inline KMVisibleTimes kmVisibleTimes(const KMGraph *g) {
    int64_t first=kmSeconds(g->rows[0].ms),last=kmSeconds(g->rows[g->count-1].ms);
    if(g->count==1 || g->span>=kmFull(g))return (KMVisibleTimes){first,last,last-first};
    int64_t width=llround(g->span/1000);
    if(width>last-first)width=last-first;
    int64_t start=llround(g->start/1000);
    if(start<first)start=first;
    if(g->start+g->span>=g->rows[g->count-1].ms || start>last-width)start=last-width;
    return (KMVisibleTimes){start,start+width,width};
}
static inline int64_t kmTickSeconds(KMVisibleTimes times,int index,int steps) {
    return steps ? times.start+(times.width*index+steps/2)/steps : times.start;
}
static inline void kmFormatDuration(long long s,char out[48]) {
    if(s>=3600)snprintf(out,48,"%lldh %lldm %llds",s/3600,s/60%60,s%60);
    else if(s>=60)snprintf(out,48,"%lldm %llds",s/60,s%60);
    else snprintf(out,48,"%llds",s);
}
static void kmReset(KMGraph *g) {
    g->start=g->rows[0].ms; g->span=kmFull(g);
}
static char *kmStrip(char *v) {
    v+=strspn(v," \t\r");
    size_t len=strlen(v);
    while(len && strchr(" \t\r",v[len-1])) v[--len]=0;
    if(len>=2 && v[0]=='"' && v[len-1]=='"') {v[len-1]=0;v++;}
    return v;
}
typedef int (*KMContinue)(void *context,size_t bytesRead);
static int kmReadProgress(KMGraph *g,const void *bytes,size_t length,int *badLine,KMContinue proceed,void *context) {
    *badLine=0;
    if(!length || length>KM_MAX_BYTES || memchr(bytes,0,length))return 0;
    g->text=malloc(length+1);
    if(!g->text)return 0;
    memcpy(g->text,bytes,length);g->text[length]=0;
    char *p=g->text;
    if(length>=3 && !memcmp(p,"\xef\xbb\xbf",3))p+=3;
    static const char *titles[]={"Voltage(V)","Current(A)","Power(W)","Resistance(R)","Energy(Wh)","Capacity(Ah)","Time(ms)"};
    int capacity=0,header=0;
    while(p && *p) {
        if(proceed && (*badLine % 128)==0 && !proceed(context,p-g->text))goto invalid;
        (*badLine)++;
        char *line=p;
        p=strchr(p,'\n');
        if(p)*p++=0;
        if(strlen(line)>512)goto invalid;
        if(!line[strspn(line," \r\t")])continue;
        char *v[7];
        for(int i=0;i<7;i++){
            char *comma=strchr(line,',');
            if((i<6 && !comma)||(i==6 && comma))goto invalid;
            if(comma)*comma=0;
            v[i]=kmStrip(line);
            if(!*v[i] || strlen(v[i])>32)goto invalid;
            if(!header && strcasecmp(v[i],titles[i]))goto invalid;
            if(comma)line=comma+1;
        }
        if(!header){header=1;continue;}
        if(g->count==KM_MAX_ROWS)goto invalid;
        if(g->count==capacity){
            capacity=capacity?capacity*2:256;
            KMRow *grown=realloc(g->rows,sizeof(KMRow)*capacity);
            if(!grown)goto invalid;
            g->rows=grown;
        }
        KMRow *r=&g->rows[g->count];r->gap=0;
        char *end;
        for(int i=0;i<6;i++){
            if(v[i][strspn(v[i],"+-0123456789.eE")])goto invalid;
            errno=0;
            r->value[i]=strtod(v[i],&end);
            if(*end || errno || !isfinite(r->value[i]) || fabs(r->value[i])>1e20)goto invalid;
            // Normalize after parsing: keep fractional zeros and exponent signs intact.
            r->value[i]=fabs(r->value[i]);
            r->raw[i]=v[i]+(v[i][0]=='-');
        }
        if(v[6][strspn(v[6],"0123456789")])goto invalid;
        errno=0;r->ms=strtoll(v[6],&end,10);
        if(*end || errno || r->ms>9007199254740991LL)goto invalid;
        if(g->count) {
            int64_t gap=r->ms-g->rows[g->count-1].ms;
            if(gap<=0)goto invalid;
            if(g->count==1 || gap<g->minSpan)g->minSpan=gap;
            if(r->value[2]>g->rows[g->selected].value[2])g->selected=g->count;
        }
        g->count++;
    }
    if(!g->count)goto invalid;
    if(g->count==1)g->minSpan=1;
    kmReset(g);*badLine=0;return 1;
invalid:
    kmFree(g);return 0;
}
static inline int kmRead(KMGraph *g,const void *bytes,size_t length,int *badLine) {
    return kmReadProgress(g,bytes,length,badLine,NULL,NULL);
}
static double kmClamp(double x,double lo,double hi) {return fmax(lo,fmin(x,hi));}
static int kmNearest(const KMGraph *g,double ms){
    int a=0,b=g->count-1;
    while(a<b){
        int m=a+(b-a)/2;
        if(g->rows[m].ms<ms)a=m+1;
        else b=m;
    }
    return a && ms-g->rows[a-1].ms<=g->rows[a].ms-ms ? a-1 : a;
}
static double kmFraction(const KMGraph *g,int i) {
    return g->count==1?.5:(g->rows[i].ms-g->start)/g->span;
}
static int kmAt(const KMGraph *g,double fraction) {
    int i=kmNearest(g,g->start+kmClamp(fraction,0,1)*g->span);
    if(g->rows[i].ms<g->start && i+1<g->count)i++;
    if(g->rows[i].ms>g->start+g->span && i>0)i--;
    return i;
}
static void kmMove(KMGraph *g,double start) {
    if(g->count==1)return;
    double lo=g->rows[0].ms,hi=g->rows[g->count-1].ms-g->span;
    start=kmClamp(start,lo,hi);
    // When a large gap fills the window, keep at least one sample visible.
    double center=g->rows[kmNearest(g,start+g->span/2)].ms;
    g->start=kmClamp(kmClamp(start,center-g->span,center),lo,hi);
    g->selected=kmAt(g,kmFraction(g,g->selected));
}
// A live segment only appends. Inspection keeps its time window and exact row.
static void kmFollow(KMGraph *next,const KMGraph *previous,int inspecting) {
    if(inspecting){
        next->span=fmin(previous->span,kmFull(next));
        kmMove(next,previous->start);
        next->selected=previous->selected<next->count?previous->selected:next->count-1;
    } else {
        kmReset(next);
        next->selected=next->count-1;
    }
}
static void kmZoom(KMGraph *g,double factor,double anchor) {
    if(!isfinite(factor)||factor<=0 || g->count==1)return;
    anchor=kmClamp(anchor,0,1);
    double span=kmClamp(g->span/factor,g->minSpan,kmFull(g));
    double start=g->start+(g->span-span)*anchor;
    g->span=span;
    kmMove(g,start);
}
// Mirror GraphScale on Android. A small number of isolated readings may
// dominate the scale. Keep the time range unchanged and flag those points.
typedef struct { double low,high; int below,above; } KMScale;
static int kmCompare(const void *a,const void *b) {
    double x=*(const double *)a,y=*(const double *)b;
    return (x>y)-(x<y);
}
// Only the two tails of the distribution are used to detect isolated
// readings. Partition in place so zooming six traces need not sort all rows.
static void kmPartition(double *v,int n,int k){
    int a=0,b=n-1;
    for(int pass=0;a<b;pass++){
        if(b-a<32 || pass>=28){
            qsort(v+a,b-a+1,sizeof(*v),kmCompare);return;
        }
        double x=v[a],y=v[(a+b)/2],z=v[b];
        double pivot=fmax(fmin(x,y),fmin(fmax(x,y),z));
        int i=a,j=b;
        while(i<=j){
            while(v[i]<pivot)++i;
            while(v[j]>pivot)--j;
            if(i<=j){double t=v[i];v[i++]=v[j];v[j--]=t;}
        }
        if(k<=j)b=j;
        else if(k>=i)a=i;
        else break;
    }
}
static void kmSortTails(double *v,int n,int limit){
    if(n<256){qsort(v,n,sizeof(*v),kmCompare);return;}
    kmPartition(v,n,limit);
    kmPartition(v+limit+1,n-limit-1,n-2*limit-2);
    qsort(v,limit+1,sizeof(*v),kmCompare);
    qsort(v+n-limit-1,limit+1,sizeof(*v),kmCompare);
}
typedef struct { double mean; int count; } KMStats;

// Full-range axes (including the navigator) need extrema, never tail sorting.
// Auto shares one partition buffer across all columns in this chart pass.
static KMScale kmSummarize(const KMGraph *g,int column,int first,int last,double *v,KMStats *stats){
    int n=0,ordered=1,end,limit;
    double sum=0,lo=INFINITY,hi=-INFINITY;
    for(int i=first;i<=last;i++){
        double value=kmValue(g,i,column);
        if(!isfinite(value))continue;
        if(v){
            if(n && value<v[n-1])ordered=0;
            v[n]=value;
        }else{
            if(value<lo)lo=value;
            if(value>hi)hi=value;
        }
        sum+=value;
        n++;
    }
    *stats=(KMStats){n?fabs(sum/n):0,n};
    if(!n)return (KMScale){0,1,0,0};
    if(!v)return (KMScale){lo,hi,0,0};
    end=n-1;limit=n/50;
    if(!ordered)kmSortTails(v,n,limit);
    double core=v[end-limit]-v[limit];
    int a=0,b=end;
    if(core>0)for(int i=1;i<=limit;i++){
        if(v[i]-v[i-1]>1.5*core)a=i;
        if(v[end-i+1]-v[end-i]>1.5*core)b=end-i;
    }
    if(v[b]<=v[a] || 2*(v[b]-v[a])>=v[end]-v[0]){a=0;b=end;}
    KMScale range={v[a],v[b],a,end-b};
    return range;
}
static KMScale kmScale(const KMGraph *g,int column,int first,int last){
    double *v=malloc((last-first+1)*sizeof(double));
    KMStats stats;
    KMScale range=kmSummarize(g,column,first,last,v,&stats);
    free(v);return range;
}
