#import "Chart.h"
#import <UniformTypeIdentifiers/UniformTypeIdentifiers.h>
#import <dispatch/dispatch.h>

static NSString *const titles[][6]={
    {@"Voltage",@"Current",@"Power",@"Resistance",@"Energy",@"Capacity"},
    {@"OUT1",@"OUT2",@"Combined",@"Input",@"OUT1 Wh",@"OUT2 Wh"},
    {@"Voltage",@"Current",@"Power",@"Battery",@"Energy",@"Combined"},
    {@"Voltage",@"Current",@"Power",@"Battery",@"Energy",@"Combined"},
    {@"Voltage",@"Current",@"Power",@"Combined",@"OUT1",@"OUT2"}
};
static NSString *const units[][6]={
    {@"V",@"A",@"W",@"Ω",@"Wh",@"Ah"},
    {@"W",@"W",@"W",@"W",@"Wh",@"Wh"},
    {@"V",@"A",@"W",@"%",@"Wh",@"W"},
    {@"V",@"A",@"W",@"%",@"Wh",@"W"},
    {@"V",@"A",@"W",@"W",@"W",@"W"}
};
static NSString *energyPercent(double fraction){
    if(fraction>0 && fraction<.00005)return @"<0.01%";
    if(fraction<1 && fraction>=.99995)return @">99.99%";
    return [NSString stringWithFormat:@"%.2f%%",fraction*100];
}
static NSString *exactTime(int64_t ms){
    if(ms%1000)return [NSString stringWithFormat:@"%lld:%02lld:%02lld.%03lld",ms/3600000,ms/60000%60,ms/1000%60,ms%1000];
    char text[48];kmFormatDuration(ms/1000,text);return [NSString stringWithUTF8String:text];
}
static NSColor *amber(void){return rgb(0xffc56b);}
static NSColor *pale(void){return rgb(0xb2c0d2);}
static NSString *kmDurationText(int64_t seconds) {
    char text[48];
    kmFormatDuration(seconds,text);
    return [NSString stringWithUTF8String:text];
}
// Compact clock labels keep the horizontal axis legible.
static NSString *elapsedTime(long long s) {
    return s>=3600?[NSString stringWithFormat:@"%lld:%02lld:%02lld",s/3600,s/60%60,s%60]:
        [NSString stringWithFormat:@"%lld:%02lld",s/60,s%60];
}
static void graphLabel(NSString *s,CGFloat x,CGFloat y,CGFloat w,CGFloat size,NSFontWeight weight,NSColor *color,NSTextAlignment align){
    NSMutableParagraphStyle *p=[[NSMutableParagraphStyle alloc] init];
    p.alignment=align;p.lineBreakMode=NSLineBreakByTruncatingTail;
    [s drawInRect:NSMakeRect(x,y,w,ceil(size*1.6)) withAttributes:@{
        NSFontAttributeName:[NSFont monospacedDigitSystemFontOfSize:size weight:weight],
        NSForegroundColorAttributeName:color,NSParagraphStyleAttributeName:p}];
}
static void graphLine(NSPoint a,NSPoint b,NSColor *c,CGFloat width) {
    [c setStroke];
    NSBezierPath *p=[NSBezierPath bezierPath];
    p.lineWidth=width;[p moveToPoint:a];[p lineToPoint:b];[p stroke];
}

static NSColor *kmColor(int page,int col) {
    enum {cyan=0x38dce6,gold=0xffc043,green=0x76ed91,orange=0xff974a,
          purple=0xd5b4ff,blue=0x81afff,combined=0xededf9};
    static const unsigned palette[][6]={
        {green,orange,blue,cyan,purple,gold},
        {cyan,gold,combined,blue,purple,0xe9a7ff},
        {green,orange,cyan,blue,purple,combined},
        {green,orange,gold,blue,purple,combined},
        {green,orange,blue,combined,cyan,gold}
    };
    return rgb(palette[page][col]);
}
static void kmOutline(NSRect b,CGFloat radius,NSColor *color,CGFloat width) {
    NSBezierPath *p=[NSBezierPath bezierPathWithRoundedRect:b xRadius:radius yRadius:radius];
    [color setStroke];p.lineWidth=width;[p stroke];
}
static CGFloat kmFit(NSString *str,CGFloat width,CGFloat size,CGFloat minimum) {
    NSFont *font=[NSFont monospacedDigitSystemFontOfSize:size weight:NSFontWeightSemibold];
    CGFloat length=[str sizeWithAttributes:@{NSFontAttributeName:font}].width;
    return MAX(minimum,MIN(size,floor(size*width/MAX(length,1))));
}
static NSString *displayNumber(double value,double step) {
    if(!isfinite(value))return @"—";
    if(step==0)return [NSString stringWithFormat:@"%.3f",value];
    if(value==0)return @"0";
    int digits=step>0?(int)kmClamp(ceil(log10(fabs(value)/step))+2,6,15):6;
    return [NSString stringWithFormat:@"%.*g",digits,value];
}
static NSString *sampleText(double value,NSString *unit){
    if(!isfinite(value))return @"—";
    if(value==0)return @"0";
    if([unit isEqualToString:@"%"] && value==round(value))return [NSString stringWithFormat:@"%.0f",value];
    return displayNumber(value,0);
}
static NSString *kmTick(double v,double step,CGFloat width) {
    if(fabs(v)<step*.00001)v=0;
    double originalStep=step;
    int decimals=0;
    while(decimals<12 && (step<.999999 || fabs(round(step)-step)>1e-6)){decimals++;step*=10;}
    NSString *s=[NSString stringWithFormat:@"%.*f",decimals,v];
    if(decimals>6 || s.length>(NSUInteger)(width/5.6))return displayNumber(v,originalStep);
    if(decimals){
        while([s hasSuffix:@"0"])s=[s substringToIndex:s.length-1];
        if([s hasSuffix:@"."])s=[s substringToIndex:s.length-1];
    }
    return s;
}

static NSString *kmLimitText(double v) {
    return [NSString stringWithFormat:@"%.14g",v];
}
static NSString *kmAxisTick(KMAxis a,int j,int divisions,BOOL fixed) {
    double v=a.low+j*a.step;
    if(!fixed)return kmTick(v,a.step,76);
    if(!j || j==divisions)return displayNumber(j?a.high:a.low,a.step);
    int digits=(int)kmClamp(ceil(-log10(a.step))+1,0,14);
    double factor=pow(10,digits);
    return displayNumber(fabs(v)<a.step*.00001?0:round(v*factor)/factor,a.step);
}

@interface KMValueButton:NSButton
@property(nonatomic,copy) NSString *reading;
@property(nonatomic,copy) NSString *metricName;
@property(nonatomic) BOOL chosen;
@property(nonatomic) int page;
@end
@implementation KMValueButton
- (BOOL)isFlipped{return YES;}
- (void)drawRect:(NSRect)dirty {
    NSRect b=NSInsetRect(self.bounds,1,1);
    int col=(int)self.tag;
    NSColor *color=kmColor(_page,col);
    CGFloat w=NSWidth(self.bounds),pad=w<124?8:12;
    fill(b,12,rgb(0x181f28));
    kmOutline(b,12,rgb(0x293643),1);
    if(self.chosen || self.isHighlighted) {
        fill(b,12,[color colorWithAlphaComponent:self.isHighlighted?.24:.115]);
        kmOutline(b,12,[color colorWithAlphaComponent:.63],1.1);
    }
    NSRect indicator=NSMakeRect(pad,12,12,12);
    if(self.chosen){
        fill(indicator,3,color);
        graphLine(NSMakePoint(pad+2.5,18),NSMakePoint(pad+5,20.5),rgb(0x0f1923),1.7);
        graphLine(NSMakePoint(pad+4.3,20.5),NSMakePoint(pad+9.5,15.4),rgb(0x0f1923),1.7);
    }else kmOutline(indicator,3,[color colorWithAlphaComponent:.85],1.2);
    graphLabel(self.metricName,pad+18,9,w-2*pad-16,w<124?11:12,NSFontWeightSemibold,
               self.chosen?color:pale(),NSTextAlignmentLeft);
    CGFloat size=kmFit(self.reading,w-2*pad,MIN(23,w*.145),9);
    graphLabel(self.reading,pad,41-.54*size,w-2*pad+1,size,NSFontWeightSemibold,
               self.chosen?rgb(0xf7fbff):rgb(0xa3b0c0),NSTextAlignmentLeft);
}
@end

typedef enum { KMDragNone,KMDragPlot,KMDragSelect,KMDragMove,KMDragLeft,KMDragRight } KMDrag;
@interface KMGraphView:NSView<NSTextFieldDelegate> {
    KMGraph _g;
    unsigned _shown,_beforeSolo;
    int _page,_ports;
    BOOL _streaming,_inspecting;
    NSButton *_follow,*_alternate,*_both;
    NSSegmentedControl *_mode;
    KMChart _c,_axes,_navigator;
    NSButton *_offScale;
    NSSegmentedControl *_smooth;
    unsigned _plotted;
    int _duplicate,_highlight;
    BOOL _idle,_hiddenActivity,_quietRange;
    KMValueButton *_cards[6];
    NSPopover *_editor;

    NSSegmentedControl *_timeZoom;
    NSPopUpButton *_axisButton;
    NSMenuItem *_scaleItems[3],*_restoreLimits;
    KMLimits _limits[6],_autoLimits[6],_savedLimits[5][6];
    int _savedMode[5],_scaleMode;
    NSTextField *_minimum[6],*_maximum[6],*_axisError;
    BOOL _clearHidden;
    NSTrackingArea *_tracking;
    NSBezierPath *_trace[6],*_markers[6],*_overview[6];
    NSSize _cacheSize;
    BOOL _dirty,_hover,_cardsDirty;
    NSButton *_summaryToggle,*_gapBack,*_gapNext;
    NSTextField *_summaryText,*_gapCount;
    NSButton *_energyToggle,*_referenceButton;
    NSView *_energyPanel;
    NSTextField *_energyText,*_fullText;
    NSLayoutConstraint *_rangeBottom;
    NSMutableData *_energyData;
    CTEnergyStats _energyStats;
    double _energyFraction;
    int _energyPage,_referenceIndex;
    BOOL _energyOpen;
    BOOL _summaryOpen,_jumped;
    NSArray<NSNumber *> *_exclusions;
    NSInteger _gapIndex;
    int _gapRight;
    double _gapMS;
    NSArray<NSString *> *_ticks[6];
    double _tickLow[6],_tickHigh[6],_tickStep[6],_tickWidth[6];
    int _tickPage[6];
    BOOL _tickFixed[6];
    KMDrag _drag;
    CGFloat _dragX;
    double _panStart,_left,_right;
}
- (instancetype)initWithGraph:(KMGraph)graph title:(NSString *)title timestamp:(NSString *)timestamp;
- (void)setStreaming:(BOOL)live;
- (void)focusExclusion:(NSInteger)ordinal;
- (void)replaceGraph:(KMGraph)graph live:(BOOL)live;
@end

@implementation KMGraphView
- (instancetype)initWithGraph:(KMGraph)graph title:(NSString *)title timestamp:(NSString *)timestamp {
    if((self=[super initWithFrame:NSMakeRect(0,0,960,660)])){
        _g=graph;
        _page=graph.cable?1:0;
        if(graph.cable)_ports=kmActivePorts(&_g);
        [self restoreTraces];
        [self updateSelection];
        self.appearance=[NSAppearance appearanceNamed:NSAppearanceNameDarkAqua];
        place(self,glyph(@"chart.xyaxis.line",16,rgb(0x41dce4)),19,14,20,20);
        NSTextField *file=text(title,15,NSFontWeightSemibold,NSColor.labelColor);
        file.toolTip=title;file.lineBreakMode=NSLineBreakByTruncatingMiddle;
        place(self,file,47,timestamp?4:13,_g.cable?-460:-170,21);
        if(timestamp)place(self,text(timestamp,12,NSFontWeightRegular,pale()),47,25,-572,18);
        _smooth=[NSSegmentedControl segmentedControlWithLabels:@[@"Raw",@"Smooth"]
            trackingMode:NSSegmentSwitchTrackingSelectOne target:self action:@selector(changeSmoothing:)];
        _smooth.segmentStyle=NSSegmentStyleRounded;
        _smooth.selectedSegmentBezelColor=rgb(0x38dce6);
        _smooth.accessibilityLabel=@"Trace smoothing";
        _smooth.selectedSegment=[NSUserDefaults.standardUserDefaults boolForKey:@"GraphSmooth"]?1:0;
        _smooth.toolTip=@"Five-sample average for the plot. Inspection and exports retain raw samples.";
        place(self,_smooth,_g.cable?-308:-18,9,140,30);
        _offScale=[NSButton buttonWithTitle:@"" target:self action:@selector(showClipping:)];
        _offScale.bordered=NO;
        _offScale.wantsLayer=YES;
        _offScale.layer.cornerRadius=14;
        _offScale.layer.backgroundColor=rgb(0x49351e).CGColor;
        _offScale.contentTintColor=amber();
        _offScale.font=[NSFont systemFontOfSize:12 weight:NSFontWeightMedium];
        _offScale.toolTip=@"Review off-scale measurements and fit all samples";
        _offScale.hidden=YES;
        place(self,_offScale,-312,121,140,28);
        if(_g.cable){
            NSSegmentedControl *mode=[NSSegmentedControl segmentedControlWithLabels:@[@"Both",@"OUT1",@"OUT2",@"Input"] trackingMode:NSSegmentSwitchTrackingSelectOne target:self action:@selector(changeProfile:)];
            _mode=mode;
            _follow=[NSButton buttonWithTitle:@"Live" target:self action:@selector(resume:)];
            _follow.hidden=YES;_follow.controlSize=NSControlSizeSmall;
            place(self,_follow,-458,23,108,22);
            _alternate=[NSButton buttonWithTitle:@"View OUT2" target:self action:@selector(switchPort:)];
            _both=[NSButton buttonWithTitle:@"View both outputs" target:self action:@selector(switchPort:)];
            for(NSButton *b in @[_alternate,_both]){
                b.hidden=YES;b.translatesAutoresizingMaskIntoConstraints=NO;[self addSubview:b];
                [b.centerYAnchor constraintEqualToAnchor:self.centerYAnchor constant:107].active=YES;
                [b.centerXAnchor constraintEqualToAnchor:self.centerXAnchor constant:b==_both?60:-78].active=YES;
            }
            mode.segmentStyle=NSSegmentStyleRounded;
            mode.selectedSegmentBezelColor=rgb(0x38dce6);
            mode.selectedSegment=0;mode.accessibilityLabel=@"Measurement group";
            place(self,mode,-18,9,280,30);
        }
        NSStackView *stack=[[NSStackView alloc] init];
        stack.orientation=NSUserInterfaceLayoutOrientationHorizontal;
        stack.distribution=NSStackViewDistributionFillEqually;
        stack.alignment=NSLayoutAttributeCenterY;
        stack.spacing=5;
        place(self,stack,17,48,-17,61);
        for(int k=0;k<6;k++){
            int col=kmOrder[k];
            KMValueButton *b=[[KMValueButton alloc] initWithFrame:NSMakeRect(0,0,125,61)];
            b.title=@"";b.bordered=NO;b.tag=col;b.target=self;b.action=@selector(metric:);
            b.translatesAutoresizingMaskIntoConstraints=NO;
            [b setContentCompressionResistancePriority:200 forOrientation:NSLayoutConstraintOrientationHorizontal];
            [stack addArrangedSubview:b];_cards[col]=b;
            [b addTrackingArea:[[NSTrackingArea alloc] initWithRect:NSZeroRect
                options:NSTrackingMouseEnteredAndExited|NSTrackingActiveInKeyWindow|NSTrackingInVisibleRect
                owner:self userInfo:@{@"metric":@(col)}]];
            [b.heightAnchor constraintEqualToConstant:61].active=YES;
        }
        // Keep both groups stationary as the range and selection change.
        _axisButton=[[NSPopUpButton alloc] initWithFrame:NSZeroRect pullsDown:YES];
        _axisButton.controlSize=NSControlSizeRegular;
        [_axisButton addItemWithTitle:@"Y-axis"];
        NSArray *names=@[@"Auto",@"Fit all",@"Zero-based"];
        for(int i=0;i<3;i++){
            NSMenuItem *item=[_axisButton.menu addItemWithTitle:names[i] action:@selector(changeScale:) keyEquivalent:@""];
            item.target=self;item.tag=i;_scaleItems[i]=item;
        }
        _restoreLimits=[_axisButton.menu addItemWithTitle:@"Restore Limits" action:@selector(changeScale:) keyEquivalent:@""];
        _restoreLimits.target=self;_restoreLimits.tag=-1;
        [_axisButton.menu addItem:NSMenuItem.separatorItem];
        NSMenuItem *edit=[_axisButton.menu addItemWithTitle:@"Edit Limits…" action:@selector(editLimits:) keyEquivalent:@""];
        edit.target=self;
        _axisButton.toolTip=@"Adjust vertical limits or change the scale";
        NSView *controls=[[NSView alloc] initWithFrame:NSMakeRect(0,0,288,40)];
        NSView *surface=controls;
        if(@available(macOS 26.0,*)){
            NSGlassEffectView *glass=[[NSGlassEffectView alloc] initWithFrame:controls.bounds];
            glass.style=NSGlassEffectViewStyleRegular;
            glass.cornerRadius=20;
            glass.contentView=controls;
            surface=glass;
            _axisButton.bordered=NO;
        }
        place(self,surface,-16,115,288,40);
        place(controls,_axisButton,7,5,113,30);
        _timeZoom=[NSSegmentedControl segmentedControlWithLabels:@[@"−",@"+",@"Reset"]
            trackingMode:NSSegmentSwitchTrackingMomentary target:self action:@selector(timeZoom:)];
        _timeZoom.segmentStyle=NSSegmentStyleRounded;
        _timeZoom.accessibilityLabel=@"Timeline zoom";
        [_timeZoom setWidth:42 forSegment:0];
        [_timeZoom setWidth:42 forSegment:1];
        [_timeZoom setToolTip:@"Zoom out on the timeline (−)" forSegment:0];
        [_timeZoom setToolTip:@"Zoom in on the timeline (+)" forSegment:1];
        [_timeZoom setToolTip:@"Show the entire timeline (0)" forSegment:2];
        place(controls,_timeZoom,-9,5,156,30);
        _summaryToggle=[NSButton buttonWithTitle:@"▸ Range stats" target:self action:@selector(toggleRange:)];
        _summaryToggle.toolTip=@"Power and energy for the visible time range";
        _summaryToggle.controlSize=NSControlSizeSmall;
        place(self,_summaryToggle,16,-3,116,22);
        _summaryText=text(@"",12,NSFontWeightMedium,pale());
        _summaryText.hidden=YES;
        _summaryText.alignment=NSTextAlignmentCenter;
        [self addSubview:_summaryText];
        _summaryText.translatesAutoresizingMaskIntoConstraints=NO;
        _rangeBottom=[_summaryText.bottomAnchor constraintEqualToAnchor:self.bottomAnchor constant:-106];
        [NSLayoutConstraint activateConstraints:@[_rangeBottom,
            [_summaryText.leadingAnchor constraintEqualToAnchor:self.leadingAnchor constant:22],
            [_summaryText.trailingAnchor constraintEqualToAnchor:self.trailingAnchor constant:-22],
            [_summaryText.heightAnchor constraintEqualToConstant:24]]];
        _energyOpen=YES;
        _energyToggle=[NSButton buttonWithTitle:@"▾ Energy stats" target:self action:@selector(toggleEnergy:)];
        _energyToggle.controlSize=NSControlSizeSmall;
        place(self,_energyToggle,136,-3,124,22);
        _energyPanel=[NSView new];
        place(self,_energyPanel,26,-32,-26,60);
        _energyText=text(@"",13,NSFontWeightSemibold,rgb(0x39dce5));
        _fullText=text(@"",12,NSFontWeightMedium,pale());
        _fullText.toolTip=@"Full recording, independent of zoom. Average uses time-weighted raw power and skips excluded or unpaired intervals.";
        place(_energyPanel,_energyText,0,2,-130,21);
        place(_energyPanel,_fullText,0,38,0,20);
        _referenceButton=[NSButton buttonWithTitle:@"Set reference" target:self action:@selector(markEnergy:)];
        _referenceButton.toolTip=@"Press R while hovering over a sample to set or clear the reference.";
        _referenceButton.controlSize=NSControlSizeSmall;
        place(_energyPanel,_referenceButton,-1,0,124,23);
        _gapBack=[NSButton buttonWithTitle:@"‹" target:self action:@selector(stepGap:)];
        _gapNext=[NSButton buttonWithTitle:@"›" target:self action:@selector(stepGap:)];
        _gapCount=text(@"",11,NSFontWeightMedium,pale());
        _gapCount.alignment=NSTextAlignmentCenter;
        _gapBack.toolTip=_gapBack.accessibilityLabel=@"Previous excluded interval";
        _gapNext.toolTip=_gapNext.accessibilityLabel=@"Next excluded interval";
        _gapBack.controlSize=_gapNext.controlSize=NSControlSizeSmall;
        place(self,_gapBack,-164,-3,30,22);
        place(self,_gapCount,-48,-5,114,18);
        place(self,_gapNext,-16,-3,30,22);
        [self indexGaps];
        [self refresh:YES];
    }
    return self;
}
- (CGFloat)graphHeight { return NSHeight(self.bounds)-(_summaryOpen?36:0)-(_energyOpen?68:0); }
- (void)toggleEnergy:(id)sender {
    _energyOpen=!_energyOpen;
    _energyToggle.title=_energyOpen?@"▾ Energy stats":@"▸ Energy stats";
    _energyToggle.accessibilityValue=_energyOpen?@"Expanded":@"Collapsed";
    _energyPanel.hidden=!_energyOpen;
    _rangeBottom.constant=_energyOpen?-106:-38;
    for(int i=0;i<6;i++)_overview[i]=nil;
    [self refresh:YES];
}
- (void)markEnergy:(id)sender {
    if(_referenceIndex)_referenceIndex=0;
    else if(!_gapRight)_referenceIndex=_g.selected+1;
    [self refresh:NO];
}
- (void)updateEnergy {
    if(!_energyData || _energyPage!=_page){
        _energyPage=_page;
        _energyData=[NSMutableData dataWithLength:sizeof(double)*_g.count];
        _energyStats=ctEnergySeries(&_g,_page,_energyData.mutableBytes);
    }
    const double *series=_energyData.bytes;
    double wh=_gapRight?NAN:series[_g.selected],total=series[_g.count-1];
    double fraction=ctEnergyShare(wh,total);
    _energyFraction=fraction;
    NSString *source=@[@"Energy",@"Combined",@"OUT1",@"OUT2",@"Input"][_page];
    if(!_energyOpen)return;
    NSString *share=isfinite(fraction)?[NSString stringWithFormat:@"    %@ of total",energyPercent(fraction)]:@"";
    NSString *delta=@"";
    if(_referenceIndex && isfinite(wh)){
        int ref=_referenceIndex-1;
        delta=[NSString stringWithFormat:@"    Δ %+.4f Wh from %@",wh-series[ref],exactTime(_g.rows[ref].ms)];
    }
    _energyText.stringValue=[NSString stringWithFormat:@"%@    %@%@%@",source,
        isfinite(wh)?[NSString stringWithFormat:@"%.4f Wh",wh]:@"—",share,delta];
    _referenceButton.title=_referenceIndex?@"Clear reference  R":@"Set reference  R";
    _referenceButton.enabled=_referenceIndex || isfinite(wh);
    _fullText.stringValue=[NSString stringWithFormat:@"Full recording    ·    %@ Wh    ·    %@ W avg    ·    %@ W peak",
        isfinite(total)?[NSString stringWithFormat:@"%.4f",total]:@"—",
        isfinite(_energyStats.average)?sampleText(_energyStats.average,@"W"):@"—",
        isfinite(_energyStats.peak)?sampleText(_energyStats.peak,@"W"):@"—"];
}
- (void)toggleRange:(id)sender {
    _summaryOpen=!_summaryOpen;
    _summaryToggle.title=_summaryOpen?@"▾ Range stats":@"▸ Range stats";
    _summaryText.hidden=!_summaryOpen;
    _summaryToggle.accessibilityValue=_summaryOpen?@"Expanded":@"Collapsed";
    for(int i=0;i<6;i++)_overview[i]=nil;
    _dirty=YES;self.needsDisplay=YES;
}
- (void)updateRange {
    if(!_summaryOpen)return;
    CTWindowPower s=ctWindowPower(&_g,_page);
    NSString *source=@[@"Power",@"Combined",@"OUT1",@"OUT2",@"Input"][_page];
    NSString *lo=s.samples?sampleText(s.low,@"W"):@"—";
    NSString *hi=s.samples?sampleText(s.high,@"W"):@"—";
    NSString *average=s.seconds>0?sampleText(3600*s.wh/s.seconds,@"W"):@"—";
    NSString *energy=s.seconds>0?[NSString stringWithFormat:@"%.6g",s.wh]:@"—";
    _summaryText.stringValue=[NSString stringWithFormat:@"%@    ·    Min %@ W    ·    Avg %@ W    ·    Peak %@ W    ·    Energy %@ Wh",source,lo,average,hi,energy];
    _summaryText.toolTip=[NSString stringWithFormat:@"Raw samples in view. Time-weighted average and energy include estimates and skip missing intervals. %.3f s included.",s.seconds];
}
- (void)updateGapCount {
    _gapCount.stringValue=_gapIndex<0?[NSString stringWithFormat:@"%ld excluded",(long)_exclusions.count]:
        [NSString stringWithFormat:@"Gap %ld of %ld",(long)_gapIndex+1,(long)_exclusions.count];
}
- (void)indexGaps {
    NSMutableArray *list=[NSMutableArray array];
    for(int i=1;i<_g.count;i++)if(ctExclusion(&_g,i))[list addObject:@(i)];
    if(!_exclusions || _gapIndex>=(NSInteger)list.count)_gapIndex=-1;
    _exclusions=list;
    _gapBack.hidden=_gapNext.hidden=_gapCount.hidden=!list.count;
    [self updateGapCount];
}
- (void)stepGap:(NSButton *)sender {
    NSInteger count=_exclusions.count;
    if(!count)return;
    NSInteger j=sender==_gapNext?_gapIndex+1:(_gapIndex<0?count-1:_gapIndex-1);
    [self focusExclusion:1+(j+count)%count];
}
- (void)focusExclusion:(NSInteger)ordinal {
    if(ordinal<1 || ordinal>(NSInteger)_exclusions.count)return;
    [self inspect];
    _gapIndex=ordinal-1;
    int right=_exclusions[_gapIndex].intValue;
    ctFrameGap(&_g,right);
    [self refresh:YES];
    _highlight=-1;
    _gapRight=right;
    _gapMS=(_g.rows[right-1].ms+_g.rows[right].ms)*.5;
    _hover=_jumped=YES;
    [self updateGapCount];
}
- (void)setStreaming:(BOOL)live {
    _streaming=live;_follow.hidden=!live;
    _follow.title=_inspecting?@"Return to live":@"● Live";
    _follow.contentTintColor=_inspecting?accent():NSColor.systemGreenColor;
    _follow.toolTip=_inspecting?@"Show the entire recording and follow the latest sample":@"Following the latest sample";
    if(live && !_inspecting)_g.selected=_g.count-1;
    [self refresh:YES];
}
- (void)inspect {
    if(_streaming && !_inspecting){_inspecting=YES;[self setStreaming:YES];}
}
- (void)resume:(id)sender {
    _hover=NO;_inspecting=NO;kmReset(&_g);[self setStreaming:YES];
    [self.window makeFirstResponder:self];
}
- (void)switchPort:(NSButton *)button {
    _mode.selectedSegment=button==_both?0:(_ports==1?1:2);
    [self changeProfile:_mode];
}
- (void)replaceGraph:(KMGraph)graph live:(BOOL)live {
    int ports=kmActivePorts(&graph);
    BOOL defaults=_page==1 && _shown==kmInitialTraces(_ports) && !_beforeSolo;
    kmFollow(&graph,&_g,_inspecting);
    if(_referenceIndex && (_referenceIndex>graph.count ||
        graph.rows[_referenceIndex-1].ms!=_g.rows[_referenceIndex-1].ms))_referenceIndex=0;
    _energyData=nil;
    kmFree(&_g);_g=graph;
    cableProfile(&_g,_page-1);
    if(defaults && ports!=_ports)_shown=kmInitialTraces(ports);
    _ports=ports;
    _highlight=-1;
    for(int i=0;i<6;i++)_overview[i]=nil;
    [self indexGaps];
    BOOL wasJumped=_jumped;
    BOOL wasGap=_gapRight && _hover;
    [self updateSelection];[self setStreaming:live];
    if(wasGap && _gapMS>=_g.start && _gapMS<=_g.start+_g.span)
        _gapRight=cableGapAt(&_g,_gapMS);
    _jumped=wasJumped && _gapRight;
}
- (NSString *)traceKey {
    if(_page==4)return [NSString stringWithFormat:@"CableTraces.input.%d",_ports];
    return _page==0?@"GraphVisible":[NSString stringWithFormat:@"CableTraces.%d.%d",_page,_page==1?_ports:0];
}
- (void)restoreTraces {
    _beforeSolo=0;
    _shown=(unsigned)[NSUserDefaults.standardUserDefaults integerForKey:self.traceKey]&KM_ALL;
    if(!_shown)_shown=_page==1?kmInitialTraces(_ports):_page==4?kmInputTraces(_ports):KM_DEFAULT;
}
- (void)updateSelection {
    _highlight=-1;
    _duplicate=kmDuplicateOutput(&_g,_page,_shown);
    _plotted=kmPlotMask(_page,_shown,_duplicate);
    _idle=kmIdleOutput(&_g,_page,_plotted);
    _hiddenActivity=_idle && !kmIdleOutput(&_g,_page,KM_DEFAULT);
}
- (void)changeProfile:(NSSegmentedControl *)control {
    memcpy(_savedLimits[_page],_limits,sizeof _limits);_savedMode[_page]=_scaleMode;
    _referenceIndex=0;
    _page=1+(int)control.selectedSegment;
    cableProfile(&_g,_page-1);
    [self restoreTraces];

    memcpy(_limits,_savedLimits[_page],sizeof _limits);_scaleMode=_savedMode[_page];
    [self updateSelection];
    for(int i=0;i<6;i++)_overview[i]=nil;
    [self refresh:YES];[self.window makeFirstResponder:self];
}
- (void)dealloc {kmFree(&_g);}
- (BOOL)isFlipped{return YES;}
- (BOOL)acceptsFirstResponder{return YES;}
- (BOOL)isOpaque{return YES;}
- (NSRect)plot {return NSMakeRect(_c.x,_c.y,_c.w,_c.h);}
- (NSRect)strip {
    CGFloat height=kmStripHeight(self.graphHeight);
    return NSMakeRect(24,self.graphHeight-38-height,NSWidth(self.bounds)-48,height);
}
- (NSRect)viewport {
    NSRect s=self.strip;
    double a=(_g.start-_g.rows[0].ms)/kmFull(&_g);
    return NSMakeRect(s.origin.x+s.size.width*a,s.origin.y,s.size.width*_g.span/kmFull(&_g),s.size.height);
}
- (void)refresh:(BOOL)redraw {
    if(redraw){_dirty=YES;_gapRight=0;_jumped=NO;}
    _cardsDirty=YES;
    self.needsDisplay=YES;
}
// AppKit coalesces input events before drawing. Format only the final sample.
- (void)viewWillDraw {
    if(_cardsDirty)[self updateCards];
    [super viewWillDraw];
}
- (void)updateCards {
    _cardsDirty=NO;
    [self updateEnergy];
    BOOL other=_idle && !_jumped && ((_page==2 && _ports==2)||(_page==3 && _ports==1));
    _alternate.hidden=_both.hidden=!other;
    _alternate.title=_ports==1?@"View OUT1":@"View OUT2";
    _timeZoom.hidden=_idle && !_jumped;
    _axisButton.enabled=!_idle;
    _smooth.enabled=!_idle;
    [_timeZoom setEnabled:_g.span>_g.minSpan forSegment:1];
    [_timeZoom setEnabled:_g.span<kmFull(&_g) forSegment:0];
    [_timeZoom setEnabled:_g.span<kmFull(&_g) forSegment:2];
    for(int k=0;k<6;k++){
        int i=kmOrder[k];
        KMValueButton *card=_cards[i];
        card.page=_page;
        card.metricName=titles[_page][i];
        card.chosen=(_shown&(1u<<i))!=0;
        card.reading=_gapRight?@"—":[NSString stringWithFormat:@"%@ %@",sampleText(kmValue(&_g,_g.selected,i),units[_page][i]),units[_page][i]];
        card.accessibilityLabel=[NSString stringWithFormat:@"%@, %@, %@",titles[_page][i],card.reading,card.chosen?@"plotted":@"hidden"];
        card.toolTip=[NSString stringWithFormat:@"%@  ·  %@\nClick to toggle (%d). Option-click to isolate or restore.",titles[_page][i],card.reading,k+1];
        if(card.chosen && !(_plotted&(1u<<i))){
            NSString *note=[NSString stringWithFormat:@"Same line as %@",titles[_page][_duplicate]];
            card.toolTip=[note stringByAppendingFormat:@"\n%@",card.toolTip];
            card.accessibilityLabel=[card.accessibilityLabel stringByAppendingFormat:@", %@",note];
        }
        card.needsDisplay=YES;
    }
}
- (void)timeZoom:(NSSegmentedControl *)control {
    switch(control.selectedSegment){
        case 0:[self zoomOut:control];break;
        case 1:[self zoomIn:control];break;
        case 2:[self resetZoom:control];break;
    }
}
- (void)changeSmoothing:(id)sender {
    [NSUserDefaults.standardUserDefaults setBool:_smooth.selectedSegment==1 forKey:@"GraphSmooth"];
    [self refresh:YES];
    [self.window makeFirstResponder:self];
}
- (void)showClipping:(NSButton *)button {
    NSMenu *menu=[NSMenu new];
    for(int k=0;k<_c.count;k++){
        int col=_c.column[k];
        KMScale f=_c.axis[col].focus;
        if(!f.above && !f.below)continue;
        NSString *detail=[NSString stringWithFormat:@"%@  ·  %d below, %d above",titles[_page][col],f.below,f.above];
        [menu addItemWithTitle:detail action:NULL keyEquivalent:@""];
    }
    [menu addItem:NSMenuItem.separatorItem];
    NSMenuItem *fit=[menu addItemWithTitle:@"Fit all samples" action:@selector(changeScale:) keyEquivalent:@""];
    fit.target=self;fit.tag=KMScaleFit;
    [menu popUpMenuPositioningItem:nil atLocation:NSMakePoint(0,NSMaxY(button.bounds)) inView:button];
}
- (void)changeScale:(NSMenuItem *)sender {
    _scaleMode=sender.tag<0?KMScaleAuto:(int)sender.tag;
    if(sender.tag==KMScaleAuto)memset(_limits,0,sizeof _limits);
    [self refresh:YES];[self.window makeFirstResponder:self];
}
- (void)endLimits:(id)sender {
    [_editor close];
    [self.window makeFirstResponder:self];
}
- (BOOL)readLimits:(int)col into:(KMLimits *)out {
    NSCharacterSet *space=NSCharacterSet.whitespaceAndNewlineCharacterSet;
    NSString *a=[[_minimum[col].stringValue stringByTrimmingCharactersInSet:space] stringByReplacingOccurrencesOfString:@"," withString:@"."];
    NSString *b=[[_maximum[col].stringValue stringByTrimmingCharactersInSet:space] stringByReplacingOccurrencesOfString:@"," withString:@"."];
    *out=(KMLimits){0,0};
    if(!a.length && !b.length)return YES;
    *out=(KMLimits){NAN,NAN};
    if((!a.length || kmParseLimit(a.UTF8String,&out->low)) &&
       (!b.length || kmParseLimit(b.UTF8String,&out->high)) &&
       kmCustom(*out) && kmLimitsValid(kmResolved(*out,_autoLimits[col])))return YES;
    _axisError.stringValue=[NSString stringWithFormat:@"%@ needs valid limits with maximum above minimum. Leave either blank for Auto.",titles[_page][col]];
    return NO;
}
- (void)updateHints:(int)col {
    KMLimits r;
    BOOL valid=[self readLimits:col into:&r];
    _axisError.stringValue=@"";
    KMLimits bounds=valid?kmResolved(r,_autoLimits[col]):_autoLimits[col];
    _minimum[col].placeholderString=[NSString stringWithFormat:@"Auto (%@)",displayNumber(bounds.low,0)];
    _maximum[col].placeholderString=[NSString stringWithFormat:@"Auto (%@)",displayNumber(bounds.high,0)];
}
- (void)controlTextDidChange:(NSNotification *)note {
    [self updateHints:(int)[note.object tag]];
}
- (void)applyLimits:(id)sender {
    KMLimits values[6]={0};
    if(!_clearHidden)memcpy(values,_limits,sizeof(values));
    for(int i=0;i<6;i++)if(_minimum[i] && ![self readLimits:i into:&values[i]])return;
    unsigned watts=kmWatts(_page);
    for(int i=0;i<6;i++)if(_minimum[i] && (watts&(1u<<i))){
        for(int j=0;j<6;j++)if(watts&(1u<<j))values[j]=values[i];
        break;
    }
    memcpy(_limits,values,sizeof(values));
    _scaleMode=KMScaleAuto;
    [self endLimits:sender];
    [self refresh:YES];
}
- (void)autoLimits:(NSButton *)sender {
    _axisError.stringValue=@"";
    if(sender.tag<0)_clearHidden=YES;
    for(int i=0;i<6;i++)if(sender.tag<0 || sender.tag==i){
        _minimum[i].stringValue=@"";
        _maximum[i].stringValue=@"";
        if(_minimum[i])[self updateHints:i];
    }
}
- (void)resizeLimits:(NSButton *)sender {
    int col=(int)sender.tag/2;
    KMLimits r;
    if(![self readLimits:col into:&r])return;
    r=kmResolved(r,_autoLimits[col]);
    r=kmResizeLimits(r,sender.tag%2?.5:2);
    if(!kmLimitsValid(r)){_axisError.stringValue=@"This scale cannot be adjusted any further.";return;}
    _axisError.stringValue=@"";
    _minimum[col].stringValue=kmLimitText(r.low);
    _maximum[col].stringValue=kmLimitText(r.high);
}
- (void)editLimits:(id)sender {
    if(self.window.attachedSheet || _editor.shown)return;
    [self prepareChart];
    KMChart automatic=kmAxisLabels(kmViewerChart(&_g,_plotted,0,_cacheSize.width,self.graphHeight,_page),kmWatts(_page));
    _clearHidden=NO;
    for(int i=0;i<6;i++){_minimum[i]=nil;_maximum[i]=nil;}
    CGFloat height=173+40*automatic.count;
    NSViewController *controller=[NSViewController new];
    NSView *root=[[NSView alloc] initWithFrame:NSMakeRect(0,0,632,height)];
    controller.view=root;
    root.appearance=self.appearance;
    _editor=[NSPopover new];
    _editor.behavior=NSPopoverBehaviorTransient;
    _editor.animates=!NSWorkspace.sharedWorkspace.accessibilityDisplayShouldReduceMotion;
    _editor.contentViewController=controller;
    place(root,text(@"Y-axis limits",18,NSFontWeightSemibold,NSColor.labelColor),23,5,500,25);
    place(root,text(@"Leave either limit blank for Auto. Use − and + to zoom vertically.",13,NSFontWeightRegular,pale()),23,32,530,22);
    NSString *headings[]={@"Measurement",@"Minimum",@"Maximum"};
    for(int j=0;j<3;j++)place(root,text(headings[j],12,NSFontWeightSemibold,pale()),j?158+(j-1)*146:23,65,110,18);
    for(int k=0;k<automatic.count;k++){
        int col=automatic.column[k];
        KMAxis axis=automatic.axis[col];
        _autoLimits[col]=(KMLimits){axis.low,axis.high};
        CGFloat y=86+40*k;
        NSString *name=(kmWatts(_page)&(1u<<col))?@"Power · W":
            [NSString stringWithFormat:@"%@ · %@",titles[_page][col],units[_page][col]];
        place(root,text(name,13,NSFontWeightSemibold,kmColor(_page,col)),23,y+6,130,20);
        for(int j=0;j<2;j++){
            double v=j?_limits[col].high:_limits[col].low;
            NSTextField *f=[NSTextField textFieldWithString:kmCustom(_limits[col]) && isfinite(v)?kmLimitText(v):@""];
            f.font=[NSFont monospacedDigitSystemFontOfSize:14 weight:NSFontWeightRegular];
            f.delegate=self;f.tag=col;
            f.alignment=NSTextAlignmentRight;
            f.accessibilityLabel=[NSString stringWithFormat:@"%@ %@",name,headings[j+1]];
            if(j)_maximum[col]=f;else _minimum[col]=f;
            place(root,f,155+j*146,y+2,138,26);
            NSButton *b=button(j?@"+":@"−",self,@selector(resizeLimits:));
            b.tag=col*2+j;
            b.toolTip=[NSString stringWithFormat:@"%@ %@",j?@"Zoom in on":@"Zoom out on",name];
            b.accessibilityLabel=b.toolTip;
            place(root,b,447+41*j,y,40,31);
        }
        [self updateHints:col];
        NSButton *autoOne=button(@"Auto",self,@selector(autoLimits:));autoOne.tag=col;
        autoOne.accessibilityLabel=[@"Auto " stringByAppendingString:name];
        place(root,autoOne,531,y,77,31);
    }
    _axisError=text(@"",12,NSFontWeightMedium,amber());
    place(root,_axisError,23,height-83,525,20);
    NSButton *all=button(@"Auto All",self,@selector(autoLimits:));all.tag=-1;
    NSButton *cancel=button(@"Cancel",self,@selector(endLimits:));cancel.keyEquivalent=@"\033";
    NSButton *apply=button(@"Apply",self,@selector(applyLimits:));apply.keyEquivalent=@"\r";
    place(root,all,19,-18,100,35);place(root,cancel,-120,-18,94,35);place(root,apply,-19,-18,96,35);
    [_editor showRelativeToRect:_axisButton.bounds ofView:_axisButton preferredEdge:NSRectEdgeMinY];
}
- (void)metric:(NSButton *)b {
    unsigned bit=1u<<b.tag;
    if(NSApp.currentEvent.modifierFlags & NSEventModifierFlagOption){
        if(_shown==bit){_shown=_beforeSolo?:KM_ALL;_beforeSolo=0;}
        else {if(!_beforeSolo)_beforeSolo=_shown;_shown=bit;}
    }else{
        _shown=kmToggle(_shown,bit);_beforeSolo=0;
    }
    for(int i=0;i<6;i++)_overview[i]=nil;
    [self updateSelection];
    if(!_beforeSolo)[NSUserDefaults.standardUserDefaults setInteger:_shown forKey:self.traceKey];
    [self refresh:YES];[self.window makeFirstResponder:self];
}
- (void)zoomIn:(id)sender {[self inspect];kmZoom(&_g,2,_gapRight?(_gapMS-_g.start)/_g.span:kmFraction(&_g,_g.selected));[self refresh:YES];[self.window makeFirstResponder:self];}
- (void)zoomOut:(id)sender {[self inspect];kmZoom(&_g,.5,kmFraction(&_g,_g.selected));[self refresh:YES];[self.window makeFirstResponder:self];}
- (void)resetZoom:(id)sender {kmReset(&_g);[self refresh:YES];[self.window makeFirstResponder:self];}
- (void)keyDown:(NSEvent *)e {
    NSString *key=e.charactersIgnoringModifiers;
    if(e.keyCode==53)[self.window performClose:nil];
    else if(_energyOpen && [key.lowercaseString isEqual:@"r"] && _referenceButton.enabled)
        [self markEnergy:nil];
    else if([key isEqual:@"+"]||[key isEqual:@"="])[self zoomIn:nil];
    else if([key isEqual:@"-"])[self zoomOut:nil];
    else if([key isEqual:@"0"])[self resetZoom:nil];
    else if(key.integerValue>=1 && key.integerValue<=6)[self metric:_cards[kmOrder[key.integerValue-1]]];
    else [super keyDown:e];
}
- (void)updateTrackingAreas {
    [super updateTrackingAreas];
    if(_tracking)[self removeTrackingArea:_tracking];
    _tracking=[[NSTrackingArea alloc] initWithRect:NSZeroRect
        options:NSTrackingMouseMoved|NSTrackingMouseEnteredAndExited|NSTrackingActiveInKeyWindow|NSTrackingInVisibleRect
        owner:self userInfo:nil];
    [self addTrackingArea:_tracking];
}
- (void)resetCursorRects {
    [super resetCursorRects];
    if(_idle && !_jumped)return;
    [self addCursorRect:self.plot cursor:NSCursor.crosshairCursor];
    [self addCursorRect:self.strip cursor:NSCursor.crosshairCursor];
    NSRect v=self.viewport;
    if(_g.span<kmFull(&_g)){
        [self addCursorRect:v cursor:NSCursor.openHandCursor];
        if(v.size.width>20)for(int j=0;j<2;j++){
            CGFloat x=j?NSMaxX(v):NSMinX(v);
            [self addCursorRect:NSMakeRect(x-5,v.origin.y,10,v.size.height) cursor:NSCursor.resizeLeftRightCursor];
        }
    }
}
- (NSPoint)location:(NSEvent *)event{return [self convertPoint:event.locationInWindow fromView:nil];}
- (double)fraction:(NSEvent *)event {
    NSRect r=self.plot;
    return kmClamp(([self location:event].x-r.origin.x)/MAX(r.size.width,1),0,1);
}
- (void)mouseEntered:(NSEvent *)e {
    NSNumber *metric=e.trackingArea.userInfo[@"metric"];
    if(!metric || _jumped)return;
    int col=metric.intValue;
    if(!(_shown&(1u<<col)))return;
    _highlight=(_plotted&(1u<<col))?col:_duplicate;
    _hover=NO;_gapRight=0;[self refresh:NO];
}
- (void)mouseExited:(NSEvent *)e { if(_jumped)return; _highlight=-1;_hover=NO;_gapRight=0;[self refresh:NO]; }
- (void)mouseMoved:(NSEvent *)e {
    if(_idle && !_jumped)return;
    if(!NSPointInRect([self location:e],NSInsetRect(self.plot,-2,-2))){
        if(_hover && !_jumped){_hover=NO;_gapRight=0;[self refresh:NO];}
        return;
    }
    [self inspect];
    if(!_idle)_jumped=NO;
    double ms=_g.start+_g.span*[self fraction:e];
    int gap=cableGapAt(&_g,ms);
    if(gap){
        _gapMS=ms;_hover=YES;
        if(gap!=_gapRight){_gapRight=gap;[self refresh:NO];}
        else self.needsDisplay=YES;
        return;
    }
    int i=kmAt(&_g,[self fraction:e]);
    if(!_hover || _gapRight || i!=_g.selected){_gapRight=0;_hover=YES;_g.selected=i;[self refresh:NO];}
}
- (void)mouseDown:(NSEvent *)e {
    if(_idle && !_jumped)return;
    [self inspect];[self.window makeFirstResponder:self];_drag=KMDragNone;
    NSPoint pt=[self location:e];
    if(NSPointInRect(pt,self.strip) && _g.count>1) {
        _hover=NO;
        if(e.clickCount==2){[self resetZoom:nil];return;}
        NSRect v=self.viewport;
        _dragX=pt.x;_panStart=_g.start;
        _left=(_g.start-_g.rows[0].ms)/kmFull(&_g);_right=_left+_g.span/kmFull(&_g);
        if(_g.span<kmFull(&_g) && v.size.width>20 && fabs(pt.x-NSMinX(v))<=5)_drag=KMDragLeft;
        else if(_g.span<kmFull(&_g) && v.size.width>20 && fabs(pt.x-NSMaxX(v))<=5)_drag=KMDragRight;
        else if(_g.span<kmFull(&_g) && NSPointInRect(pt,NSInsetRect(v,-2,0)))_drag=KMDragMove;
        else _drag=KMDragSelect;
        return;
    }
    if(!NSPointInRect(pt,self.plot))return;
    [self mouseMoved:e];
    if(e.clickCount==2){[self zoomIn:nil];return;}
    _drag=KMDragPlot;_dragX=pt.x;_panStart=_g.start;
}
- (void)mouseDragged:(NSEvent *)e {
    if(_drag==KMDragNone)return;
    CGFloat x=[self location:e].x;
    NSRect s=self.strip;
    double t=kmClamp((x-s.origin.x)/s.size.width,0,1);
    if(_drag==KMDragPlot){
        kmMove(&_g,_panStart+(_dragX-x)*_g.span/self.plot.size.width);
        _g.selected=kmAt(&_g,[self fraction:e]);
    }else if(_drag==KMDragMove)kmMove(&_g,_panStart+(x-_dragX)*kmFull(&_g)/s.size.width);
    else if(_drag==KMDragLeft)kmSelectRange(&_g,MIN(t,_right-_g.minSpan/kmFull(&_g)),_right);
    else if(_drag==KMDragRight)kmSelectRange(&_g,_left,MAX(t,_left+_g.minSpan/kmFull(&_g)));
    else {
        if(fabs(x-_dragX)<3)return;
        kmSelectRange(&_g,(_dragX-s.origin.x)/s.size.width,t);
    }
    [self refresh:YES];
}
- (void)mouseUp:(NSEvent *)e {
    if(_drag==KMDragSelect && fabs([self location:e].x-_dragX)<3){
        double t=(_dragX-self.strip.origin.x)/self.strip.size.width;
        double ms=_g.rows[0].ms+t*kmFull(&_g);
        kmMove(&_g,ms-_g.span*.5);_g.selected=kmAt(&_g,(ms-_g.start)/_g.span);
        [self refresh:YES];
    }
    _drag=KMDragNone;
    self.needsDisplay=YES;
}
- (void)scrollWheel:(NSEvent *)e {
    if(_idle && !_jumped)return;
    if(!NSPointInRect([self location:e],self.plot))return;
    [self inspect];
    double dx=e.scrollingDeltaX,dy=e.scrollingDeltaY;
    if(fabs(dx)>fabs(dy)){
        kmMove(&_g,_g.start-dx*(e.hasPreciseScrollingDeltas?1:18)*_g.span/self.plot.size.width);
    }else{
        kmZoom(&_g,exp(kmClamp(dy*(e.hasPreciseScrollingDeltas?.012:.18),-.8,.8)),[self fraction:e]);
    }
    _g.selected=kmAt(&_g,[self fraction:e]);[self refresh:YES];
}
- (void)magnifyWithEvent:(NSEvent *)e {
    if(_idle && !_jumped)return;
    if(!NSPointInRect([self location:e],self.plot))return;
    [self inspect];
    kmZoom(&_g,exp(e.magnification),[self fraction:e]);
    _g.selected=kmAt(&_g,[self fraction:e]);[self refresh:YES];
}
- (NSPoint)point:(int)i column:(int)col {
    KMAxis a=_c.axis[col];double value=kmValue(&_g,i,col);
    double y=kmY(a,value);
    if(!_scaleMode && kmOutside(a,value))y=value<a.focus.low?1:0;
    return NSMakePoint(_c.x+kmFraction(&_g,i)*_c.w,_c.y+y*_c.h);
}
- (void)buildTrace:(int)col {
    NSBezierPath *line=[NSBezierPath bezierPath];
    line.lineJoinStyle=NSLineJoinStyleRound;line.lineCapStyle=NSLineCapStyleRound;
    line.lineWidth=[units[_page][col] isEqualToString:@"Wh"]?2.1:(_c.count==1?1.8:1.35);
    NSBezierPath *markers=[NSBezierPath bezierPath];
    CGFloat lastX=-100;int lastSide=0,priorSide=0;
    for(int start=_c.first;start<=_c.last;){
        KMBucket b=kmBucket(&_g,col,start,_c.last,_c.w*2);
        for(int j=0;j<b.count;j++){
            int i=b.index[j];if(!isfinite(kmValue(&_g,i,col)))continue;NSPoint p=[self point:i column:col];
            int side=_scaleMode?0:kmOutside(_c.axis[col],kmValue(&_g,i,col));
            if(_smooth.selectedSegment==1 && !side && ![units[_page][col] isEqualToString:@"Wh"])
                p.y=_c.y+kmY(_c.axis[col],kmSmooth(&_g,i,col))*_c.h;
            if(i==_c.first || _g.rows[i].gap || !isfinite(kmValue(&_g,i-1,col)) || (side && side==priorSide && kmCustom(_limits[col]))) [line moveToPoint:p];
            else [line lineToPoint:p];
            priorSide=side;
            if(!side || (lastSide==side && p.x-lastX<8))continue;
            [markers moveToPoint:NSMakePoint(p.x-4,p.y-side*2)];
            [markers lineToPoint:NSMakePoint(p.x+4,p.y-side*2)];
            [markers lineToPoint:NSMakePoint(p.x,p.y-side*9)];
            [markers closePath];lastX=p.x;lastSide=side;
        }
        start=b.index[b.count-1]+1;
    }
    _trace[col]=line;_markers[col]=markers;
    if(_overview[col])return;
    // The navigator keeps its full-recording scale and paths while zooming.
    KMGraph all=_g;kmReset(&all);
    KMAxis a=_navigator.axis[col];
    NSRect s=NSInsetRect(self.strip,0,3);
    NSBezierPath *small=[NSBezierPath bezierPath];small.lineWidth=1;
    small.lineJoinStyle=NSLineJoinStyleRound;
    for(int start=0;start<all.count;){
        KMBucket b=kmBucket(&all,col,start,all.count-1,s.size.width);
        for(int j=0;j<b.count;j++){
            int i=b.index[j];if(!isfinite(kmValue(&all,i,col)))continue;
            NSPoint p=NSMakePoint(s.origin.x+kmFraction(&all,i)*s.size.width,
                                  s.origin.y+kmY(a,kmValue(&all,i,col))*s.size.height);
            if(!i || all.rows[i].gap || !isfinite(kmValue(&all,i-1,col)))[small moveToPoint:p];else [small lineToPoint:p];
        }
        start=b.index[b.count-1]+1;
    }
    _overview[col]=small;
}
- (void)prepareChart {
    if(!NSEqualSizes(_cacheSize,self.bounds.size)){
        _cacheSize=self.bounds.size;_dirty=YES;
        for(int i=0;i<6;i++)_overview[i]=nil;
    }
    if(!_dirty)return;
    _dirty=NO;
    [self updateRange];
    if(_idle && !_jumped){
        _offScale.hidden=YES;
        [self.window invalidateCursorRectsForView:self];
        return;
    }
    _c=kmViewerChart(&_g,_plotted,_scaleMode,_cacheSize.width,self.graphHeight,_page);
    _quietRange=_page>=1 && _page<=3 && kmQuiet(&_g,_c.first,_c.last,_plotted);
    if(!_overview[_c.column[0]]){
        KMGraph all=_g;kmReset(&all);
        _navigator=kmViewerChart(&all,_plotted,KMScaleNavigator,_cacheSize.width,self.graphHeight,_page);
    }
    BOOL fixed=NO;
    for(int k=0;k<_c.count;k++)if(kmCustom(_limits[_c.column[k]]))fixed=YES;
    if(!_scaleMode && fixed)kmApplyLimits(&_c,&_g,_limits);
    _restoreLimits.hidden=!fixed || !_scaleMode;
    BOOL custom=fixed && _scaleMode==KMScaleAuto;
    for(int i=0;i<3;i++)_scaleItems[i].state=(!custom && i==_scaleMode)?NSControlStateValueOn:NSControlStateValueOff;
    NSString *mode=custom?@"Custom":_scaleItems[_scaleMode].title;
    _axisButton.itemArray.firstObject.title=mode;
    _axisButton.accessibilityLabel=[@"Y-axis, " stringByAppendingString:mode];
    _offScale.hidden=_scaleMode || !_c.clipped;
    NSString *warning=[NSString stringWithFormat:@"%d off scale  ▾",_c.clipped];
    _offScale.attributedTitle=[[NSAttributedString alloc] initWithString:warning attributes:@{
        NSForegroundColorAttributeName:amber(),NSFontAttributeName:_offScale.font}];
    _axes=kmAxisLabels(_c,kmWatts(_page));
    double measured[6]={0};
    NSDictionary *tickFont=@{NSFontAttributeName:[NSFont monospacedDigitSystemFontOfSize:12 weight:NSFontWeightMedium]};
    NSDictionary *unitFont=@{NSFontAttributeName:[NSFont monospacedDigitSystemFontOfSize:12 weight:NSFontWeightBold]};
    for(int k=0;k<_c.count;k++){
        int col=_c.column[k];
        KMAxis a=_c.axis[col];
        BOOL manual=!_scaleMode && kmCustom(_limits[col]);
        if(_ticks[col].count!=_c.divisions+1 || _tickPage[col]!=_page || _tickFixed[col]!=manual ||
           _tickLow[col]!=a.low || _tickHigh[col]!=a.high || _tickStep[col]!=a.step){
            NSMutableArray *labels=[NSMutableArray arrayWithCapacity:_c.divisions+1];
            double width=[units[_page][col] sizeWithAttributes:unitFont].width;
            for(int j=0;j<=_c.divisions;j++){
                NSString *label=kmAxisTick(a,j,_c.divisions,manual);
                [labels addObject:label];
                width=MAX(width,[label sizeWithAttributes:tickFont].width);
            }
            _ticks[col]=labels;_tickLow[col]=a.low;_tickHigh[col]=a.high;_tickStep[col]=a.step;
            _tickPage[col]=_page;_tickFixed[col]=manual;_tickWidth[col]=width;
        }
        measured[col]=_tickWidth[col];
    }
    kmLayoutAxes(&_axes,_cacheSize.width,measured);
    _c.x=_axes.x;_c.w=_axes.w;
    for(int k=0;k<_c.count;k++)[self buildTrace:_c.column[k]];
    [self.window invalidateCursorRectsForView:self];
}
- (void)drawAxes {
    NSRect r=self.plot;
    fill(r,0,rgb(0x141c25));
    NSBezierPath *grid=[NSBezierPath bezierPath];
    CGFloat dash[]={3,3};[grid setLineDash:dash count:2 phase:0];grid.lineWidth=.7;
    int rows=_c.divisions;
    for(int j=1;j<rows;j++){
        CGFloat y=_c.y+_c.h*j/rows;
        [grid moveToPoint:NSMakePoint(_c.x,y)];[grid lineToPoint:NSMakePoint(NSMaxX(r),y)];
    }
    int intervals=(int)kmClamp(floor(_c.w/105),2,10);
    KMVisibleTimes times=kmVisibleTimes(&_g);
    if(times.width<intervals)intervals=(int)times.width;
    for(int j=0;j<=intervals;j++){
        double f=intervals?(double)j/intervals:.5;
        CGFloat x=_c.x+_c.w*f;
        if(j>0 && j<intervals){
            [grid moveToPoint:NSMakePoint(x,_c.y)];[grid lineToPoint:NSMakePoint(x,NSMaxY(r))];
        }
        CGFloat width=intervals?_c.w/intervals:130;
        CGFloat center=x;
        if(f==0)center+=MAX(0,width/2-x+10);
        if(f==1)center-=MAX(0,width/2-(NSWidth(self.bounds)-x)+10);
        NSString *t=elapsedTime(kmTickSeconds(times,j,intervals));
        graphLabel(t,center-width/2,NSMaxY(r)+12,width,kmFit(t,width,12,9),NSFontWeightRegular,pale(),NSTextAlignmentCenter);
    }
    [rgb(0x415063) setStroke];[grid stroke];kmOutline(r,0,rgb(0x435264),1);
    int left=(_axes.count+1)/2;
    for(int k=0;k<_axes.count;k++) {
        int col=_axes.column[k];NSColor *color=kmColor(_page,col);
        if((_c.count>_axes.count) && (kmWatts(_page)&(1u<<col)))color=pale();
        BOOL before=k<left;
        CGFloat x=_axes.labelX[col];
        CGFloat width=_axes.labelWidth[col];
        NSTextAlignment align=before?NSTextAlignmentRight:NSTextAlignmentLeft;
        graphLabel(units[_page][col],x,_axes.y-26,width,12,NSFontWeightBold,color,align);
        for(int j=0;j<=rows;j++){
            NSString *label=_ticks[col][rows-j];
            CGFloat y=_axes.y+_axes.h*j/rows;
            CGFloat size=kmFit(label,width,12,8);
            graphLabel(label,x,y-.64*size,width,size,NSFontWeightMedium,color,align);
        }
    }
}
- (void)drawOverview {
    NSRect s=self.strip,v=self.viewport;
    fill(s,5,rgb(0x1c2836));
    for(int k=0;k<_c.count;k++){
        int col=_c.column[k];
        [[kmColor(_page,col) colorWithAlphaComponent:.75] setStroke];[_overview[col] stroke];
    }
    NSColor *shade=[rgb(0x070e16) colorWithAlphaComponent:.82];
    if(_g.span<kmFull(&_g)){
        fill(NSMakeRect(s.origin.x,s.origin.y,MAX(0,NSMinX(v)-NSMinX(s)),s.size.height),0,shade);
        fill(NSMakeRect(NSMaxX(v),s.origin.y,MAX(0,NSMaxX(s)-NSMaxX(v)),s.size.height),0,shade);
    }
    CGFloat x=NSMinX(s)+s.size.width*(_g.count==1?.5:((_gapRight?_gapMS:_g.rows[_g.selected].ms)-_g.rows[0].ms)/kmFull(&_g));
    graphLine(NSMakePoint(x,NSMinY(s)),NSMakePoint(x,NSMaxY(s)),rgb(0xf1f6fe),1);
    kmOutline(s,4,rgb(0x49586b),1);
    if(_g.span<kmFull(&_g)){
        fill(v,2,[rgb(0x73e8f4) colorWithAlphaComponent:.21]);
        kmOutline(v,MIN(3,v.size.width*.5),rgb(0x87f4ff),2.5);
        for(int side=0;side<2;side++) {
            CGFloat edge=side?NSMaxX(v):NSMinX(v);
            fill(NSMakeRect(edge-3.5,NSMidY(v)-13,7,26),3,rgb(0xb3f5ff));
        }
    }
}
- (void)drawCursor {
    CGFloat x=_c.x+(_gapRight?(_gapMS-_g.start)/_g.span:kmFraction(&_g,_g.selected))*_c.w;
    graphLine(NSMakePoint(x,_c.y),NSMakePoint(x,_c.y+_c.h),[rgb(0xf6faff) colorWithAlphaComponent:.75],1.1);
    if(!_gapRight)for(int k=0;k<_c.count;k++){
        int col=_c.column[k];if(!isfinite(kmValue(&_g,_g.selected,col)))continue;NSPoint p=[self point:_g.selected column:col];
        fill(NSMakeRect(p.x-5,p.y-5,10,10),5,rgb(0x111922));
        fill(NSMakeRect(p.x-3.5,p.y-3.5,7,7),3.5,kmColor(_page,col));
    }
    if(!_hover || _drag==KMDragPlot)return;
    // Anchor the inspector to the side with more space. Its values are
    // readings from a single row, including out-of-range values.
    BOOL hasShare=NO;
    if(!_gapRight)for(int k=0;k<_c.count;k++){
        int col=_c.column[k];
        if([units[_page][col] isEqual:@"Wh"] && isfinite(ctTraceShare(&_g,col)))hasShare=YES;
    }
    BOOL showOverall=!_gapRight && isfinite(_energyFraction) && (!hasShare || (_page==1 && _ports==3));
    CGFloat width=MIN((hasShare || showOverall)?300:250,floor(_c.w*.5)-16);
    CGFloat height=_gapRight?104:46+25*_c.count;
    CGFloat left=x>NSMidX(self.plot)?x-width-12:x+12;
    CGFloat top=_c.y+10;
    NSRect box=NSMakeRect(left,top,width,height);
    BOOL contrast=NSWorkspace.sharedWorkspace.accessibilityDisplayShouldIncreaseContrast;
    BOOL solid=contrast || NSWorkspace.sharedWorkspace.accessibilityDisplayShouldReduceTransparency;
    fill(box,14,[rgb(0x080e16) colorWithAlphaComponent:solid?1:.94]);
    kmOutline(box,14,contrast?pale():rgb(0x475363),1);
    if(_gapRight){
        int64_t a=_g.rows[_gapRight-1].ms,b=_g.rows[_gapRight].ms;
        BOOL excluded=_g.rows[_gapRight].gap;
        NSString *lines[]={
            [NSString stringWithFormat:@"%.3f s gap",(b-a)/1000.0],
            [NSString stringWithFormat:@"%@ – %@",exactTime(a),exactTime(b)],
            excluded?@"Excluded from energy totals":[NSString stringWithFormat:@"Combined · %.4f Wh",cableEstimatedWh(&_g,_gapRight)],
            excluded?@"No energy added":@"Estimated and included"
        };
        for(int j=0;j<4;j++)graphLabel(lines[j],left+12,top+9+22*j,width-24,kmFit(lines[j],width-24,13,9),NSFontWeightMedium,j==0?accent():pale(),NSTextAlignmentLeft);
        return;
    }
    KMRow row=_g.rows[_g.selected];
    NSString *time=[NSString stringWithFormat:@"Elapsed   %@",exactTime(row.ms)];
    if(showOverall){
        NSString *profile=@[@"Energy",@"Combined",@"OUT1",@"OUT2",@"Input"][_page];
        time=[NSString stringWithFormat:@"%@   ·   %@ %@",time,profile,energyPercent(_energyFraction)];
    }
    graphLabel(time,left+13,top+10,width-26,kmFit(time,width-26,13,9),NSFontWeightMedium,rgb(0xf0f5fc),NSTextAlignmentLeft);
    graphLine(NSMakePoint(left+10,top+33),NSMakePoint(left+width-10,top+33),rgb(0x303c4c),1);
    for(int k=0;k<_c.count;k++){
        int col=_c.column[k];CGFloat y=top+39+25*k;
        NSColor *color=kmColor(_page,col);
        int side=_scaleMode?0:kmOutside(_c.axis[col],kmValue(&_g,_g.selected,col));
        NSString *name=width<179?units[_page][col]:titles[_page][col];
        NSString *val=[NSString stringWithFormat:@"%@ %@%@",sampleText(kmValue(&_g,_g.selected,col),units[_page][col]),units[_page][col],side?(side>0?@" ↑":@" ↓"):@""];
        if([units[_page][col] isEqual:@"Wh"]){
            double share=ctTraceShare(&_g,col);
            if(isfinite(share))val=[NSString stringWithFormat:@"%@  (%@)",val,energyPercent(share)];
        }
        CGFloat label=width<179?25:76;
        graphLabel(name,left+13,y,label,12,NSFontWeightMedium,color,NSTextAlignmentLeft);
        CGFloat space=width-label-28;
        graphLabel(val,left+label+14,y,space,kmFit(val,space,13,9),NSFontWeightSemibold,color,NSTextAlignmentRight);
    }
}
- (void)drawRect:(NSRect)dirty {
    [self prepareChart];
    CGFloat w=NSWidth(self.bounds),h=NSHeight(self.bounds);
    fill(self.bounds,0,rgb(0x0d131a));
    NSRect panel=NSMakeRect(14,161,w-28,h-189);
    fill(panel,18,rgb(0x181f28));
    kmOutline(panel,18,rgb(0x293643),1);
    if(_energyOpen && isfinite(_energyFraction)){
        NSRect track=NSMakeRect(26,h-64,w-52,5);
        fill(track,2.5,rgb(0x364351));
        track.size.width*=fmax(0,fmin(1,_energyFraction));
        if(track.size.width>0)fill(track,2.5,rgb(0x39dce5));
    }
    if(_idle && !_jumped){
        NSString *message=_page==2 || _page==3?[NSString stringWithFormat:@"No output activity on OUT%d",_page-1]:@"No output activity recorded";
        if(_alternate && !_alternate.hidden)
            message=_ports==1?@"No activity on OUT2. This recording has activity on OUT1.":@"No activity on OUT1. This recording has activity on OUT2.";
        graphLabel(_hiddenActivity && _alternate.hidden?@"No activity in selected traces":message,14,NSMidY(panel)-12,w-28,16,NSFontWeightSemibold,pale(),NSTextAlignmentCenter);
        return;
    }
    KMRow row=_g.rows[_g.selected];
    NSString *readout=_gapRight?@"Sampling gap    ·    No sample":[NSString stringWithFormat:@"%@    ·    Sample %d of %d",exactTime(row.ms),_g.selected+1,_g.count];
    BOOL zoomed=_g.span<kmFull(&_g);
    KMVisibleTimes times=kmVisibleTimes(&_g);
    NSString *values[]={kmDurationText(times.start),kmDurationText(times.end),kmDurationText(times.width)};
    NSString *labels[]={@"Start",@"End",@"Width"};
    CGFloat limit=w-312;
    if(!_offScale.hidden)limit-=146;
    CGFloat left=18,space=limit-left-3;
    NSColor *widthColor=zoomed?rgb(0x76efd1):rgb(0xe1eaf6);
    if(space>=520) {
        // Fixed columns keep the values stationary as the cursor moves.
        CGFloat cell=MIN(122,floor((space-224)/3)),x=left+space-cell*3;
        graphLabel(readout,left,127,x-left-10,kmFit(readout,x-left-10,13,10),
                   NSFontWeightMedium,rgb(0xe1eaf6),NSTextAlignmentLeft);
        for(int i=0;i<3;i++,x+=cell) {
            graphLabel(labels[i],x,118,cell-5,11,NSFontWeightMedium,pale(),NSTextAlignmentRight);
            graphLabel(values[i],x,133,cell-5,kmFit(values[i],cell-5,13,9),
                       NSFontWeightSemibold,i==2?widthColor:rgb(0xe1eaf6),NSTextAlignmentRight);
        }
    } else {
        // A second line clears the zoom buttons and off-scale count on small windows.
        NSString *range=[NSString stringWithFormat:@"Start %@   ·   End %@   ·   Width %@",values[0],values[1],values[2]];
        graphLabel(readout,left,118,space,kmFit(readout,space,12,9),NSFontWeightMedium,rgb(0xe1eaf6),NSTextAlignmentLeft);
        graphLabel(range,left,135,space,kmFit(range,space,12,9),NSFontWeightMedium,widthColor,NSTextAlignmentLeft);
    }
    [self drawAxes];
    [NSGraphicsContext saveGraphicsState];NSRectClip(self.plot);
    for(int k=0;k<_c.count;k++){
        int col=_c.column[k];
        if(col==_highlight)continue;
        [[kmColor(_page,col) colorWithAlphaComponent:_highlight<0?1:.23] setStroke];
        [_trace[col] stroke];
    }
    if(_highlight>=0){
        [kmColor(_page,_highlight) setStroke];
        NSBezierPath *line=_trace[_highlight];
        CGFloat width=line.lineWidth;
        line.lineWidth=width+1.2;[line stroke];line.lineWidth=width;
    }
    if(!_scaleMode && _c.clipped)for(int k=0;k<_c.count;k++){[amber() setFill];[_markers[_c.column[k]] fill];}
    [NSGraphicsContext restoreGraphicsState];
    [self drawOverview];
    [self drawCursor];
    if(_quietRange && !_gapRight)graphLabel(@"No activity in this range",_c.x,_c.y+_c.h*.5-8,_c.w,14,NSFontWeightSemibold,pale(),NSTextAlignmentCenter);
    CGFloat available=w-272-(_exclusions.count?204:16);
    NSString *help=available>=785?@"Click tiles to toggle  ·  Option-click to isolate  ·  Hover to inspect  ·  Scroll or pinch to zoom  ·  Drag below the plot to select a range":
                           @"Click tiles to toggle  ·  Option-click to isolate  ·  Hover to inspect  ·  Drag the timeline to zoom";
    if(available<650)help=@"Hover to inspect  ·  Scroll to zoom  ·  Drag timeline to select";
    if(available<400)help=@"Hover to inspect";
    graphLabel(help,266,h-23,available,11,NSFontWeightRegular,pale(),NSTextAlignmentCenter);
}
@end
