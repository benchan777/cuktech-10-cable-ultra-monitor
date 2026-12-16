#pragma once
#include "GraphCore.h"

// The CSV column index is also the bit index, independent of display order.
enum { KM_ALL=63, KM_DEFAULT=(1<<0)|(1<<1)|(1<<2)|(1<<4) };
static const int kmOrder[6]={0,1,2,4,5,3};
static unsigned kmToggle(unsigned shown,unsigned bit) {
    unsigned next=(shown^bit)&KM_ALL;
    return next?next:shown;
}
typedef struct {
    double low,high,step;
    KMScale focus;
} KMAxis;
typedef struct {
    int first,last,divisions,count,clipped;
    int column[6];
    double x,y,w,h,labelX[6],labelWidth[6];
    KMAxis axis[6];
} KMChart;

static double kmY(KMAxis a,double value) {
    return kmClamp((a.high-value)/(a.high-a.low),0,1);
}
static KMAxis kmTicks(double lo,double hi,int col,int divisions,unsigned shown,KMScale focus) {
    int nonnegative=lo>=0;
    double range=hi-lo;
    if(range<=0 || range<fmax(1e-18,fabs(lo)*1e-13)){
        double margin=fmax(.001,fabs(lo)*.05);
        lo-=margin;hi+=margin;range=hi-lo;
    }
    // Different units get independent, evenly spaced ticks on the same grid.
    // Extra headroom keeps power legible when it closely tracks current.
    double lower=lo-range*.05,upper=hi+range*.05;
    if(col==2 && (shown&2))upper+=range*.18;
    if(col==1 && (shown&4))lower-=range*.10;
    if(col==5 && (shown&16))upper+=range*.22;
    if(nonnegative)lower=fmax(0,lower);
    double unit=pow(10,floor(log10((upper-lower)/divisions)));
    const double choices[]={1,1.2,1.5,2,2.5,3,4,5,6,7.5,8,10,12,15,20};
    for(size_t i=0;i<sizeof(choices)/sizeof(*choices);i++) {
        double step=unit*choices[i];
        double base=floor(lower/step)*step;
        if(base+step*divisions<upper)continue;
        // Center any spare ticks, without needlessly going below zero.
        double room=floor((base+step*divisions-upper)/step);
        base-=ceil(room*.5)*step;
        if(nonnegative)base=fmax(0,base);
        return (KMAxis){base,base+step*divisions,step,focus};
    }
    return (KMAxis){lower,upper,(upper-lower)/divisions,focus};
}

static KMAxis kmAxis(const KMGraph *g,int col,int first,int last,int divisions,int full,unsigned shown) {
    KMScale focus=kmScale(g,col,first,last);
    double lo=focus.low,hi=focus.high;
    if(full && (focus.above || focus.below)) {
        for(int i=first;i<=last;i++) {
            lo=fmin(lo,g->rows[i].value[col]);
            hi=fmax(hi,g->rows[i].value[col]);
        }
    }
    return kmTicks(lo,hi,col,divisions,shown,focus);
}

static int kmOutside(KMAxis a,double value) {
    return value<a.focus.low?-1:(value>a.focus.high?1:0);
}
// Each axis gets only the space needed by its widest tick or unit.
// The plot always keeps at least 306 points at the minimum window width.
static void kmLayoutAxes(KMChart *c,double width,const double *measured) {
    const double margin=24,plotGap=10,axisGap=12;
    int left=(c->count+1)/2;
    double budget=width-306-2*margin-2*plotGap-(c->count>2?(c->count-2)*axisGap:0);
    double maxLabel=fmin(76,floor(budget/c->count));
    double pos=margin;
    for(int k=0;k<c->count;k++){
        int col=c->column[k];
        double need=measured?ceil(measured[col])+2:44;
        c->labelWidth[col]=kmClamp(need,22,maxLabel);
        if(k<left){
            c->labelX[col]=pos;
            pos+=c->labelWidth[col]+(k+1==left?plotGap:axisGap);
        }
    }
    c->x=pos;
    pos=width-margin;
    for(int k=c->count-1;k>=left;k--){
        int col=c->column[k];
        pos-=c->labelWidth[col];
        c->labelX[col]=pos;
        pos-=(k==left?plotGap:axisGap);
    }
    c->w=pos-c->x;
}
static double kmStripHeight(double height){return kmClamp(height-538,42,54);}
static KMChart kmChart(const KMGraph *g,unsigned shown,int full,double width,double height) {
    KMChart c={0};
    if(!(shown&KM_ALL))shown=KM_DEFAULT;
    for(int k=0;k<6;k++)if(shown&(1u<<kmOrder[k]))c.column[c.count++]=kmOrder[k];
    kmLayoutAxes(&c,width,NULL);
    c.y=199;c.h=fmax(60,height-c.y-76-kmStripHeight(height));
    c.divisions=(int)kmClamp(floor(c.h/55),4,9);
    c.first=kmAt(g,0);c.last=kmAt(g,1);
    int outliers=0;
    for(int k=0;k<c.count;k++) {
        int col=c.column[k];
        c.axis[col]=kmAxis(g,col,c.first,c.last,c.divisions,full,shown);
        KMScale focus=c.axis[col].focus;
        outliers+=focus.below+focus.above;
    }
    // Count timestamps, so a simultaneous drop on V, A and W counts once.
    if(outliers)for(int i=c.first;i<=c.last;i++)for(int k=0;k<c.count;k++){
        int col=c.column[k];
        if(kmOutside(c.axis[col],g->rows[i].value[col])){c.clipped++;break;}
    }
    return c;
}

// A zeroed pair means the metric follows the visible time range.
typedef struct { double low,high; } KMLimits;
static inline int kmLimitsValid(KMLimits r) {
    double size=fmax(fabs(r.low),fabs(r.high));
    return isfinite(r.low) && isfinite(r.high) && size<=1e20 &&
        r.high-r.low>=fmax(1e-12,size*1e-12);
}
// A single NaN marks the edge that follows the current viewport.
// The all-zero initializer continues to mean both edges are automatic.
static inline int kmCustom(KMLimits r) {
    return kmLimitsValid(r) || (isnan(r.low) != isnan(r.high));
}
static inline KMLimits kmResolved(KMLimits r,KMLimits automatic) {
    if(!kmCustom(r))return automatic;
    if(!isnan(r.low) && !isnan(r.high))return r;
    int lower=isnan(r.low);
    KMLimits result={lower?automatic.low:r.low,lower?r.high:automatic.high};
    if(kmLimitsValid(result))return result;
    // A pan may leave all readings beyond the pinned edge.
    double anchor=lower?r.high:r.low;
    double width=fmax(automatic.high-automatic.low,fmax(.001,fabs(anchor)*.05));
    if(lower)result.low=fmax(-1e20,anchor-width);
    else result.high=fmin(1e20,anchor+width);
    return result;
}
static inline int kmParseLimit(const char *s,double *result) {
    char *end;
    if(!s || !*s || strspn(s,"0123456789.+-Ee")!=strlen(s))return 0;
    errno=0;
    *result=strtod(s,&end);
    return !errno && end!=s && !*end && isfinite(*result);
}
static inline KMLimits kmResizeLimits(KMLimits r,double factor) {
    double width=(r.high-r.low)*factor,base=(r.low+r.high-width)*.5;
    if(r.low>=0)base=fmax(0,base);
    return (KMLimits){base,base+width};
}
static inline void kmApplyLimits(KMChart *c,const KMGraph *g,const KMLimits *limits) {
    int custom=0;
    for(int k=0;k<c->count;k++){
        int col=c->column[k];
        if(!kmCustom(limits[col]))continue;
        KMLimits r=kmResolved(limits[col],(KMLimits){c->axis[col].low,c->axis[col].high});
        if(!kmLimitsValid(r))continue;
        custom=1;
        c->axis[col]=(KMAxis){r.low,r.high,(r.high-r.low)/c->divisions,{r.low,r.high,0,0}};
    }
    if(!custom)return;
    c->clipped=0;
    for(int i=c->first;i<=c->last;i++){
        int clipped=0;
        for(int k=0;k<c->count;k++){
            int col=c->column[k];
            KMAxis *a=&c->axis[col];
            int side=kmOutside(*a,g->rows[i].value[col]);
            if(!side)continue;
            clipped=1;
            if(kmCustom(limits[col])){
                if(side<0)a->focus.below++;else a->focus.above++;
            }
        }
        c->clipped+=clipped;
    }
}

// Preserve both extrema in chronological order even for dense recordings.
typedef struct { int index[4],count; } KMBucket;
static KMBucket kmBucket(const KMGraph *g,int col,int i,int last,double pixels) {
    int end=i,lo=i,hi=i;
    double bin=floor(kmFraction(g,i)*pixels);
    while(end<last && !g->rows[end+1].gap && isfinite(g->rows[end+1].value[col])==isfinite(g->rows[i].value[col]) && floor(kmFraction(g,end+1)*pixels)==bin) {
        ++end;
        if(g->rows[end].value[col]<g->rows[lo].value[col])lo=end;
        if(g->rows[end].value[col]>g->rows[hi].value[col])hi=end;
    }
    int ids[]={i,lo<hi?lo:hi,lo<hi?hi:lo,end};
    KMBucket b={{i},1};
    for(int k=1;k<4;k++)if(ids[k]>b.index[b.count-1])b.index[b.count++]=ids[k];
    return b;
}
static void kmSelectRange(KMGraph *g,double left,double right) {
    if(g->count==1)return;
    double first=g->rows[0].ms;
    left=kmClamp(left,0,1);right=kmClamp(right,0,1);
    g->span=kmClamp(fabs(right-left)*kmFull(g),g->minSpan,kmFull(g));
    kmMove(g,first+fmin(left,right)*kmFull(g));
}

// Profile slots containing watts, in the same order as cableMap.
static unsigned kmWatts(int page) {
    static const unsigned masks[]={4,15,36,36,60};
    return masks[page];
}

// Keep all traces for drawing and inspection. Only label each power axis once.
static KMChart kmAxisLabels(KMChart chart,unsigned watts) {
    int n=0,seen=0;
    for(int k=0;k<chart.count;k++){
        int col=chart.column[k];
        if(watts&(1u<<col)){
            if(seen)continue;
            seen=1;
        }
        chart.column[n++]=col;
    }
    chart.count=n;
    return chart;
}

enum { KMScaleAuto, KMScaleFit, KMScaleZero, KMScaleNavigator };

// Both profile. Use the complete session so sequential loads count as dual output.
static int kmActivePorts(const KMGraph *g){
    int ports=0;
    for(int i=0;i<g->count && ports!=3;i++)for(int j=0;j<2;j++){
        double watts=g->rows[i].value[j],energy=g->rows[i].value[4+j];
        if((isfinite(watts) && fabs(watts)>=.0005) ||
           (isfinite(energy) && fabs(energy)>=.0005))ports|=1<<j;
    }
    return ports;
}
static unsigned kmInputTraces(int ports) {
    return 5u | ((unsigned)ports<<4);
}
static unsigned kmInitialTraces(int ports){
    return ports==1?17u:ports==2?34u:7u;
}

// Only merge traces with matching coverage and values for the entire recording.
// Keep the original selection so toggling the output restores Combined.
static int kmDuplicateOutput(const KMGraph *g,int page,unsigned shown) {
    if(page==0)return -1;
    int combined=page==1?2:page==4?3:5;
    if(!(shown&(1u<<combined)))return -1;
    unsigned outputs=shown & (page==1?3u:page==4?48u:4u);
    for(int col=0;col<6;col++)if(outputs&(1u<<col)){
        int same=1;
        for(int i=0;i<g->count;i++){
            double a=g->rows[i].value[col],b=g->rows[i].value[combined];
            if(a==b || (isnan(a)&&isnan(b)))continue;
            same=0;break;
        }
        if(same)return col;
    }
    return -1;
}

static unsigned kmPlotMask(int page,unsigned shown,int duplicate) {
    if(duplicate<0)return shown;
    return shown & ~(1u<<(page==1?2:page==4?3:5));
}

static double kmMeanMagnitude(const KMGraph *g,int col,int first,int last) {
    double sum=0;
    int count=0;
    for(int i=first;i<=last;i++){
        double value=g->rows[i].value[col];
        if(isfinite(value)){sum+=value;count++;}
    }
    return count?fabs(sum/count):0;
}

// Expand tick bounds only. Preserve the original focus for clipping and inspection.
static KMAxis kmMinimumSpan(KMAxis axis,double minimum,int divisions) {
    KMScale f=axis.focus;
    if(f.high-f.low>=minimum)return axis;
    double low=(f.low+f.high-minimum)*.5;
    if(f.low>=0)low=fmax(0,low);
    return kmTicks(low,low+minimum,-1,divisions,0,f);
}

static KMChart kmViewerChart(const KMGraph *g,unsigned shown,int mode,double w,double h,int page) {
    // Overview preserves all extrema, even when the main Auto plot clips outliers.
    int full=mode!=KMScaleAuto;
    int adaptive=!full || mode==KMScaleNavigator;
    KMChart c=kmChart(g,shown,full,w,h);
    unsigned power=kmWatts(page)&shown;
    int sharedPower=(power&(power-1))!=0;
    double wattsMinimum=2;
    for(int k=0;k<c.count;k++){
        int col=c.column[k];
        KMAxis a=c.axis[col];
        if(mode==KMScaleNavigator){
            KMScale raw={INFINITY,-INFINITY,0,0};
            for(int i=c.first;i<=c.last;i++){
                double v=g->rows[i].value[col];
                if(!isfinite(v))continue;
                raw.low=fmin(raw.low,v);raw.high=fmax(raw.high,v);
            }
            if(isfinite(raw.low))a.focus=raw;
            c.axis[col]=a;
        }
        if(mode==KMScaleZero){
            c.axis[col]=kmTicks(fmin(0,a.low),fmax(0,a.high),-1,c.divisions,0,a.focus);
        }else if(adaptive && (power&(1u<<col))){
            // Every selected power trace must fit its own adaptive minimum.
            wattsMinimum=fmax(wattsMinimum,.2*kmMeanMagnitude(g,col,c.first,c.last));
            if(!sharedPower)c.axis[col]=kmMinimumSpan(a,wattsMinimum,c.divisions);
        }else if(adaptive && page!=1 && col==1){
            double ampsMinimum=fmax(.2,.2*kmMeanMagnitude(g,col,c.first,c.last));
            c.axis[col]=kmMinimumSpan(a,ampsMinimum,c.divisions);
        }else if(adaptive && page!=1 && col==0 && a.high-a.low<.5){
            // Avoid visually amplifying millivolt fluctuations.
            double low=(a.focus.low+a.focus.high)*.5-.25;
            if(a.focus.low>=0)low=fmax(0,low);
            c.axis[col]=kmTicks(low,low+.5,col,c.divisions,shown,a.focus);
        }
    }
    if(!sharedPower)return c;
    double lo=INFINITY,hi=-INFINITY;
    for(int col=0;col<6;col++)if(power&(1u<<col)){
        KMScale f=c.axis[col].focus;
        // Missing input readings must not introduce a synthetic zero.
        for(int i=c.first;i<=c.last;i++){
            double v=g->rows[i].value[col];
            if(!isfinite(v))continue;
            lo=fmin(lo,full?v:f.low);
            hi=fmax(hi,full?v:f.high);
            if(!full)break;
        }
    }
    if(!isfinite(lo)){lo=0;hi=1;}
    if(mode==KMScaleZero){lo=fmin(0,lo);hi=fmax(0,hi);}
    KMAxis shared=kmTicks(lo,hi,-1,c.divisions,0,(KMScale){lo,hi,0,0});
    if(adaptive)shared=kmMinimumSpan(shared,wattsMinimum,c.divisions);
    for(int col=0;col<6;col++)if(power&(1u<<col))c.axis[col]=shared;
    // A previously clipped point may now fit the wider common scale.
    c.clipped=0;
    for(int i=c.first;i<=c.last;i++){
        int clipped=0;
        for(int k=0;k<c.count;k++){
            int col=c.column[k];
            int side=kmOutside(c.axis[col],g->rows[i].value[col]);
            if(!side)continue;
            clipped=1;
            if(power&(1u<<col)){
                if(side<0)c.axis[col].focus.below++;else c.axis[col].focus.above++;
            }
        }
        c.clipped+=clipped;
    }
    return c;
}

static int kmQuiet(const KMGraph *g,int first,int last,unsigned shown) {
    for(int i=first;i<=last;i++)for(int col=0;col<6;col++){
        if(!(shown&(1u<<col)))continue;
        double v=g->rows[i].value[col];
        // Match the three decimal places shown in the inspector.
        if(isfinite(v) && fabs(v)>=.0005)return 0;
    }
    return 1;
}

// Centered moving average for rendering only. Never span a recording gap.
static int kmIdleOutput(const KMGraph *g,int page,unsigned shown) {
    return page>=1 && page<=3 && kmQuiet(g,0,g->count-1,shown);
}

static double kmSmooth(const KMGraph *g,int i,int col) {
    double sum=g->rows[i].value[col];
    if(!isfinite(sum))return sum;
    int count=1;
    for(int dir=-1;dir<=1;dir+=2)for(int n=1;n<=2;n++){
        int j=i+n*dir;
        if(j<0 || j>=g->count || g->rows[dir<0?j+1:j].gap)break;
        double v=g->rows[j].value[col];
        if(!isfinite(v))break;
        sum+=v;count++;
    }
    return sum/count;
}
