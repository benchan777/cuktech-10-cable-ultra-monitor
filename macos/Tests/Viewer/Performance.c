// Keep allocation/work assertions independent of host speed. Timings are diagnostic.
#include <assert.h>
#include <stdlib.h>
#include <time.h>
static int allocations;
static void *trackedMalloc(size_t bytes) { allocations++; return malloc(bytes); }
#define malloc trackedMalloc
#include "Cable.h"
#include "Chart.h"
#undef malloc

static void measure(int n) {
    KMGraph g={.count=n,.rows=calloc(n,sizeof(KMRow)),.minSpan=1000};
    assert(g.rows);
    for(int i=0;i<n;i++){
        double *v=g.rows[i].value;
        g.rows[i].ms=i*1000;
        v[0]=12+.01*sin(i*.1);
        v[1]=1.7+.08*cos(i*.23);
        v[2]=v[0]*v[1];
        v[4]=i*.0056;
    }
    kmReset(&g);
    const int modes[]={KMScaleAuto,KMScaleNavigator};
    for(int k=0;k<2;k++){
        int mode=modes[k];
        clock_t start=clock();
        for(int j=0;j<40;j++){
            g.start=k?0:j*1000;
            g.span=k?kmFull(&g):kmFull(&g)*.8;
            allocations=0;
            KMChart c=kmViewerChart(&g,KM_DEFAULT,mode,1200,850,2);
            assert(allocations <= (k?0:1));
            assert(c.stats[2].count==c.last-c.first+1 && c.clipped==0);
            assert(c.axis[0].high-c.axis[0].low>=.5);
            assert(c.axis[2].high-c.axis[2].low>=.2*c.stats[2].mean);
        }
        printf("%d samples, %s %.3f ms per scale pass\n",n,k?"navigator":"Auto",
               1000.*(clock()-start)/CLOCKS_PER_SEC/40);
    }
    int vertices=0;
    for(int i=0;i<n;){
        KMBucket b=kmBucket(&g,2,i,n-1,500);
        vertices+=b.count;
        i=b.index[b.count-1]+1;
    }
    assert(vertices<=4*501);
    // Changing profiles must not rewrite the projected rows.
    g.cable=calloc(n,sizeof(CableRow));
    assert(g.cable && !g.original && sizeof(CableRow)==20*sizeof(double));
    g.cable[n-1].value[11]=77;
    cableProfile(&g,3);
    assert(kmValue(&g,n-1,2)==77 && g.rows[n-1].value[2]!=77);
    kmFree(&g);
}
int main(void) {
    measure(3600);
    measure(30000);
    measure(100000);
    return 0;
}
