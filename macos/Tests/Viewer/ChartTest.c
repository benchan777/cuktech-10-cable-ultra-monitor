#include "Chart.h"
#include <assert.h>
static KMGraph readFile(const char *path){
    FILE *f=fopen(path,"rb");assert(f);fseek(f,0,SEEK_END);long size=ftell(f);rewind(f);
    char *bytes=malloc(size);assert(fread(bytes,1,size,f)==(size_t)size);fclose(f);
    KMGraph g={0};int line;assert(kmRead(&g,bytes,size,&line));free(bytes);return g;
}
static void check(KMGraph *g,unsigned mask,double w,double h,int full) {
    KMChart c=kmChart(g,mask,full,w,h);
    assert(c.x>=24 && c.w>=305 && c.x+c.w<=w-24 && c.h>=260);
    double widths[]={45.7,17.8,14,59.6,28,62};
    for(int trial=0;trial<2;trial++){
        if(trial)for(int j=0;j<6;j++)widths[j]=110;
        kmLayoutAxes(&c,w,widths);
        assert(c.w>=306);
        double end=24;
        for(int k=0;k<c.count;k++){
            int col=c.column[k];
            if(k==(c.count+1)/2){assert(end+10==c.x);end=c.x+c.w+10;}
            else if(k>0)end+=12;
            assert(c.labelX[col]==end && c.labelWidth[col]>=22);
            end+=c.labelWidth[col];
        }
        assert(end<=w-24);
        if(!trial && mask==KM_DEFAULT){
            assert(c.labelX[1]-c.labelX[0]==60);
            assert(c.labelX[4]-c.labelX[2]==34);
            assert(c.w==w-214);
        }
    }
    assert(c.first<=g->selected && c.last>=g->selected);
    unsigned actual=0;
    for(int k=0;k<c.count;k++) {
        int col=c.column[k];actual|=1u<<col;
        KMAxis a=c.axis[col];assert(a.low>=0 && isfinite(a.step) && a.high>a.low && a.step>0);
        for(int i=c.first;i<=c.last;i++) {
            double v=g->rows[i].value[col];
            if(full || !kmOutside(a,v))assert(a.low<=v && v<=a.high);
            assert(kmY(a,v)>=0 && kmY(a,v)<=1);
        }
        for(int i=c.first;i<=c.last;){
            KMBucket b=kmBucket(g,col,i,c.last,c.w);
            assert(b.count>0 && b.count<=4 && b.index[0]==i);
            double lo=g->rows[i].value[col],hi=lo;
            for(int j=1;j<b.count;j++) {
                assert(b.index[j]>b.index[j-1] && b.index[j]<=c.last);
                double v=g->rows[b.index[j]].value[col];lo=fmin(lo,v);hi=fmax(hi,v);
            }
            for(;i<=b.index[b.count-1];i++)assert(g->rows[i].value[col]>=lo && g->rows[i].value[col]<=hi);
        }
    }
    assert(actual==mask);
}
static void testTails(void){
    for(int trial=0;trial<170;trial++){
        int n=trial==0?KM_MAX_ROWS:1+rand()%5500;
        double *a=malloc(n*sizeof(*a)),*b=malloc(n*sizeof(*b));
        for(int i=0;i<n;i++){
            a[i]=trial%4==0?rand()%20:trial%4==1?n-i:trial%4==2?i%2?i:n-i:rand();
        }
        memcpy(b,a,n*sizeof(*a));qsort(b,n,sizeof(*b),kmCompare);
        kmSortTails(a,n,n/50);
        for(int j=0;j<=n/50;j++)assert(a[j]==b[j] && a[n-1-j]==b[n-1-j]);
        free(a);free(b);
    }
    puts("Partial sorting matches all reference tails through 65,535 readings.");
}
static void testLarge(void){
    KMGraph g={0};g.rows=calloc(KM_MAX_ROWS,sizeof(KMRow));g.count=KM_MAX_ROWS;g.minSpan=1000;
    for(int i=0;i<g.count;i++){
        g.rows[i].ms=i*1000LL;
        for(int j=0;j<6;j++)g.rows[i].value[j]=j==4||j==5?i*.001:(double)(rand()%50000)/500;
    }
    kmReset(&g);check(&g,KM_ALL,710,580,0);
    kmSelectRange(&g,.1,.93);check(&g,KM_ALL,1790,992,1);
    g.selected=kmAt(&g,.6);kmZoom(&g,100000,.6);check(&g,KM_ALL,892,638,0);kmFree(&g);
    g.count=1;g.rows=calloc(1,sizeof(KMRow));g.minSpan=1;kmReset(&g);
    check(&g,KM_ALL,710,580,0);kmFree(&g);
}
static void testLimits(void) {
    KMLimits pinned={15,NAN},autoRange={19,25.2};
    assert(!kmCustom((KMLimits){0,0}));
    assert(kmCustom(pinned));
    KMLimits span=kmResolved(pinned,autoRange);
    assert(span.low==15 && span.high==25.2);
    span=kmResolved(pinned,(KMLimits){1,3});
    assert(span.low==15 && span.high>15);
    span=kmResolved((KMLimits){NAN,21},autoRange);
    assert(span.low==19 && span.high==21);
    assert(!kmCustom((KMLimits){22,21}));
    double value;
    assert(kmParseLimit("14.664",&value) && value==14.664);
    assert(!kmParseLimit("8x",&value) && !kmParseLimit("NaN",&value) && !kmParseLimit("",&value));
    assert(!kmLimitsValid((KMLimits){10,10}) && !kmLimitsValid((KMLimits){1,0}));
    assert(!kmLimitsValid((KMLimits){-INFINITY,5}));
    KMLimits r=kmResizeLimits((KMLimits){0,5},2);
    assert(r.low==0 && r.high==10);
    r=kmResizeLimits((KMLimits){-2,6},.5);
    assert(r.low==0 && r.high==4);
    KMRow rows[10]={0};
    for(int i=0;i<10;i++){
        rows[i].ms=i*1000;rows[i].value[0]=(14660+i)/1000.;rows[i].value[1]=i;
    }
    KMGraph g={.rows=rows,.count=10,.minSpan=1};
    kmReset(&g);
    KMLimits limits[6]={{14.662,14.666},{2,6}};
    KMChart c=kmChart(&g,KM_ALL,0,892,638);
    KMChart partial=c;
    KMLimits oneSide[6]={{14.662,NAN}};
    kmApplyLimits(&partial,&g,oneSide);
    assert(partial.axis[0].low==14.662 && partial.axis[0].high==c.axis[0].high);
    assert(partial.clipped==2);
    double power=c.axis[2].low;
    kmApplyLimits(&c,&g,limits);
    assert(c.clipped==5 && c.axis[2].low==power);
    assert(c.axis[0].focus.below==2 && c.axis[0].focus.above==3);
    assert(c.axis[0].low==14.662 && c.axis[0].high==14.666);
    assert(fabs(kmY(c.axis[0],14.664)-.5)<1e-9);
    kmSelectRange(&g,.34,.55);
    c=kmChart(&g,1,0,710,580);
    kmApplyLimits(&c,&g,limits);
    assert(!c.clipped && c.axis[0].low==14.662 && c.axis[0].high==14.666);
    kmReset(&g);
    c=kmChart(&g,1,1,710,580);
    assert(c.axis[0].low<=14.66 && c.axis[0].high>=14.669);
    assert(rows[0].value[0]==14.66 && rows[9].value[0]==14.669);
}
int main(int argc,char **argv) {
    testLimits();
    assert(argc==2||argc==3);testTails();testLarge();
    KMGraph g=readFile(argv[1]);
    for(unsigned m=1;m<=KM_ALL;m++) {
        check(&g,m,710,580,0);check(&g,m,1790,992,1);
        for(int k=0;k<6;k++){unsigned n=kmToggle(m,1u<<k);assert(n && n<=KM_ALL);}
    }
    kmSelectRange(&g,.8,.2);assert(fabs(g.span/kmFull(&g)-.6)<1e-8);
    kmZoom(&g,2,.4);g.selected=kmAt(&g,.65);check(&g,KM_ALL,892,638,0);
    kmSelectRange(&g,0,0);assert(g.span==g.minSpan);check(&g,KM_ALL,892,638,0);kmFree(&g);
    if(argc>2){
        g=readFile(argv[2]);KMChart c=kmChart(&g,KM_DEFAULT,0,892,638);
        assert(c.count==4 && c.clipped==3 && c.axis[0].high-c.axis[0].low<.05);
        for(int k=0;k<c.count;k++){int j=c.column[k];printf("Column %d: %.8g to %.8g, step %.8g\n",j,c.axis[j].low,c.axis[j].high,c.axis[j].step);}
        check(&g,KM_ALL,710,580,1);check(&g,KM_ALL,892,638,0);
        kmSelectRange(&g,.9992,1);g.selected=kmAt(&g,1);
        assert(g.selected==4375 && g.rows[g.selected].value[0]==.003);
        assert(!kmChart(&g,KM_ALL,0,892,638).clipped);kmFree(&g);
    }
    puts("All 63 trace combinations, scales, dense peaks and timeline selection passed.");
}
