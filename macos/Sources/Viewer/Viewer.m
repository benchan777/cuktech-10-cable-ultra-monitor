#import <AppKit/AppKit.h>
static NSColor *rgb(unsigned n) {
    return [NSColor colorWithSRGBRed:((n>>16)&255)/255. green:((n>>8)&255)/255.
                                blue:(n&255)/255. alpha:1];
}
static NSColor *accent(void) { return NSColor.controlAccentColor; }
static NSColor *ink(void) { return NSColor.labelColor; }
static NSColor *muted(void) { return NSColor.secondaryLabelColor; }
static NSColor *paper(void) { return NSColor.windowBackgroundColor; }
static NSColor *card(void) { return NSColor.controlBackgroundColor; }
// Coordinates are measured from the top left. Negative origins pin to the
// opposite edge. A nonpositive size specifies the remaining edge inset.
static void place(NSView *parent,NSView *child,CGFloat x,CGFloat y,CGFloat w,CGFloat h) {
    [parent addSubview:child];
    child.translatesAutoresizingMaskIntoConstraints=NO;
    [NSLayoutConstraint activateConstraints:@[
        x>=0 ? [child.leadingAnchor constraintEqualToAnchor:parent.leadingAnchor constant:x]
             : [child.trailingAnchor constraintEqualToAnchor:parent.trailingAnchor constant:x],
        y>=0 ? [child.topAnchor constraintEqualToAnchor:parent.topAnchor constant:y]
             : [child.bottomAnchor constraintEqualToAnchor:parent.bottomAnchor constant:y],
        w>0 ? [child.widthAnchor constraintEqualToConstant:w]
            : [child.trailingAnchor constraintEqualToAnchor:parent.trailingAnchor constant:w],
        h>0 ? [child.heightAnchor constraintEqualToConstant:h]
            : [child.bottomAnchor constraintEqualToAnchor:parent.bottomAnchor constant:h]
    ]];
}
static NSTextField *text(NSString *value,CGFloat size,NSFontWeight weight,NSColor *color) {
    NSTextField *field=[NSTextField labelWithString:value?:@""];
    field.font=[NSFont systemFontOfSize:size weight:weight];
    field.textColor=color;
    field.lineBreakMode=NSLineBreakByTruncatingTail;
    [field setContentCompressionResistancePriority:250 forOrientation:NSLayoutConstraintOrientationHorizontal];
    return field;
}
static NSImage *symbol(NSString *name,CGFloat size) {
    NSImage *i=[NSImage imageWithSystemSymbolName:name accessibilityDescription:nil];
    return [i imageWithSymbolConfiguration:[NSImageSymbolConfiguration configurationWithPointSize:size
                                                                                         weight:NSFontWeightMedium]];
}
static NSImageView *glyph(NSString *name,CGFloat size,NSColor *color) {
    NSImageView *image=[NSImageView imageViewWithImage:symbol(name,size)];
    image.contentTintColor=color;
    image.imageScaling=NSImageScaleProportionallyDown;
    return image;
}
static NSButton *button(NSString *title,id target,SEL action) {
    NSButton *b=[NSButton buttonWithTitle:title target:target action:action];
    b.bezelStyle=NSBezelStyleRounded;
    b.controlSize=NSControlSizeLarge;
    b.font=[NSFont systemFontOfSize:13 weight:NSFontWeightMedium];
    return b;
}
static void fill(NSRect r,CGFloat radius,NSColor *c) {
    [c setFill];
    [[NSBezierPath bezierPathWithRoundedRect:r xRadius:radius yRadius:radius] fill];
}
#import "Bridge.h"
#import "Cable.h"
#import "GraphView.h"

// Keep short transfers invisible. All AppKit work runs on the main queue.
@interface CTCSVTransfer : NSObject
@property(nonatomic,strong) NSProgress *progress;
@property(nonatomic,strong) NSPanel *panel;
@property(nonatomic,strong) NSProgressIndicator *bar;
@property(nonatomic,strong) NSButton *cancelButton;
@property(nonatomic,strong) NSTimer *timer;
@property(nonatomic) BOOL finished;
@end
@implementation CTCSVTransfer
- (instancetype)initWithTitle:(NSString *)title url:(NSURL *)url {
    if((self=[super init])){
        _progress=[NSProgress discreteProgressWithTotalUnitCount:-1];
        _progress.cancellable=YES;
        __weak CTCSVTransfer *weakSelf=self;
        dispatch_after(dispatch_time(DISPATCH_TIME_NOW,250*NSEC_PER_MSEC),dispatch_get_main_queue(),^{
            [weakSelf present:title file:url.lastPathComponent];
        });
    }
    return self;
}
- (void)present:(NSString *)title file:(NSString *)name {
    if(self.finished)return;
    NSPanel *panel=[[NSPanel alloc] initWithContentRect:NSMakeRect(0,0,360,118)
        styleMask:NSWindowStyleMaskTitled backing:NSBackingStoreBuffered defer:NO];
    self.panel=panel;
    panel.title=title;
    panel.releasedWhenClosed=NO;
    NSTextField *file=[NSTextField labelWithString:name];
    file.frame=NSMakeRect(20,80,320,19);
    file.lineBreakMode=NSLineBreakByTruncatingMiddle;
    [panel.contentView addSubview:file];
    self.bar=[[NSProgressIndicator alloc] initWithFrame:NSMakeRect(20,53,320,16)];
    self.bar.maxValue=1;
    [self.bar setAccessibilityLabel:title];
    [panel.contentView addSubview:self.bar];
    self.cancelButton=[NSButton buttonWithTitle:@"Cancel" target:self action:@selector(cancel:)];
    self.cancelButton.frame=NSMakeRect(242,10,104,32);
    self.cancelButton.keyEquivalent=@"\033";
    [panel.contentView addSubview:self.cancelButton];
    [self refresh];
    [panel center];
    [panel makeKeyAndOrderFront:nil];
    __weak CTCSVTransfer *weakSelf=self;
    self.timer=[NSTimer scheduledTimerWithTimeInterval:0.1 repeats:YES block:^(NSTimer *timer){
        [weakSelf refresh];
    }];
}
- (void)refresh {
    BOOL waiting=self.progress.totalUnitCount<=0;
    self.bar.indeterminate=waiting;
    if(waiting)[self.bar startAnimation:nil];
    else self.bar.doubleValue=self.progress.fractionCompleted;
    self.cancelButton.enabled=self.progress.cancellable && !self.progress.cancelled;
}
- (void)cancel:(id)sender {
    if(!self.progress.cancellable)return;
    [self.progress cancel];
    self.cancelButton.enabled=NO;
    self.panel.title=@"Cancelling…";
}
- (void)finish {
    self.finished=YES;
    [self.timer invalidate];
    [self.panel close];
}
@end

void CTWriteCSV(NSURL *url,CTExport writer) {
    CTCSVTransfer *job=[[CTCSVTransfer alloc] initWithTitle:@"Exporting CSV" url:url];
    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED,0),^{
        writer(url,job.progress);
        dispatch_async(dispatch_get_main_queue(),^{ [job finish]; });
    });
}
static int csvContinue(void *context,size_t offset){
    NSProgress *progress=(__bridge NSProgress *)context;
    progress.completedUnitCount=offset;
    return !progress.cancelled;
}

// Each ticket owns one window and rejects delayed results after closing.
@interface CTViewer:NSWindowController<NSWindowDelegate,NSToolbarDelegate>
@property(nonatomic,copy) CTExport snapshot;
@property(nonatomic) NSUInteger generation;
@property(nonatomic) NSInteger pendingGap;
@property(nonatomic,copy) NSString *key;
@property(nonatomic) NSUInteger ticket;
@end
static NSMutableDictionary<NSNumber *,CTViewer *> *windows;
static NSUInteger serial;
BOOL CTGraphOpen(NSUInteger ticket){return windows[@(ticket)]!=nil;}
void CTCancelGraph(NSUInteger ticket){[windows removeObjectForKey:@(ticket)];}
NSUInteger CTBeginGraph(NSString *key){return CTBeginGraphAtGap(key,0);}
NSUInteger CTBeginGraphAtGap(NSString *key,NSInteger gap){
    if(!windows)windows=[NSMutableDictionary new];
    for(CTViewer *existing in windows.allValues){
        if([existing.key isEqualToString:key]){
            if(gap>0){
                if(existing.window)[(KMGraphView *)existing.window.contentView focusExclusion:gap];
                else existing.pendingGap=gap;
            }
            [existing.window makeKeyAndOrderFront:nil];
            return 0;
        }
    }
    CTViewer *viewer=[[CTViewer alloc] initWithWindow:nil];
    viewer.pendingGap=gap;
    viewer.key=key;viewer.ticket=++serial;
    windows[@(serial)]=viewer;
    return serial;
}
@implementation CTViewer
- (NSArray *)toolbarAllowedItemIdentifiers:(NSToolbar *)bar {
    return @[@"back",NSToolbarFlexibleSpaceItemIdentifier,@"open",@"save"];
}
- (NSArray *)toolbarDefaultItemIdentifiers:(NSToolbar *)bar {
    return [self toolbarAllowedItemIdentifiers:bar];
}
- (NSToolbarItem *)toolbar:(NSToolbar *)bar itemForItemIdentifier:(NSString *)key willBeInsertedIntoToolbar:(BOOL)insert {
    NSToolbarItem *item=[[NSToolbarItem alloc] initWithItemIdentifier:key];
    BOOL back=[key isEqual:@"back"],open=[key isEqual:@"open"];
    item.label=back?@"Back":open?@"Open CSV":@"Save CSV";
    item.toolTip=item.label;item.target=self;
    item.action=back?@selector(back:):open?@selector(openCSV:):@selector(saveCSV:);
    item.image=symbol(back?@"chevron.backward":open?@"folder":@"square.and.arrow.up",15);
    return item;
}
- (BOOL)validateToolbarItem:(NSToolbarItem *)item {
    return item.action!=@selector(saveCSV:) || self.snapshot!=nil;
}
- (void)back:(id)sender { [self.window close]; }
- (void)openCSV:(id)sender { CTOpenGraph(); }
- (void)storeFrames {
    if(![self.key containsString:@":"] && self.window)
        [self.window saveFrameUsingName:[@"CuktechGraph." stringByAppendingString:self.key]];
}
- (void)windowWillClose:(NSNotification *)notification {
    [self.window saveFrameUsingName:@"CuktechGraph"];
    [self storeFrames];
    self.generation++;self.snapshot=nil;self.window.contentView=nil;
    CTCancelGraph(self.ticket);
}
- (void)saveCSV:(id)sender {
    CTExport data=self.snapshot;if(!data)return;
    NSSavePanel *panel=NSSavePanel.savePanel;
    panel.allowedContentTypes=@[UTTypeCommaSeparatedText];panel.nameFieldStringValue=@"Cuktech-Power.csv";
    [panel beginSheetModalForWindow:self.window completionHandler:^(NSModalResponse response){
        if(response!=NSModalResponseOK)return;
        CTWriteCSV(panel.URL,data);
    }];
}
- (void)showGraph:(KMGraph)graph title:(NSString *)name timestamp:(NSString *)timestamp snapshot:(CTExport)data live:(BOOL)live {
    if(self.window){
        self.snapshot=data;
        [(KMGraphView *)self.window.contentView replaceGraph:graph live:live];
        return;
    }
    if(!self.window){
        NSWindow *w=[[NSWindow alloc] initWithContentRect:NSMakeRect(0,0,1000,680)
            styleMask:NSWindowStyleMaskTitled|NSWindowStyleMaskClosable|NSWindowStyleMaskMiniaturizable|NSWindowStyleMaskResizable
            backing:NSBackingStoreBuffered defer:NO];
        w.releasedWhenClosed=NO;w.delegate=self;w.title=@"Cuktech";w.toolbarStyle=NSWindowToolbarStyleUnifiedCompact;
        NSToolbar *toolbar=[[NSToolbar alloc] initWithIdentifier:@"RecordingGraph"];
        toolbar.delegate=self;toolbar.displayMode=NSToolbarDisplayModeIconAndLabel;
        w.toolbar=toolbar;w.contentMinSize=NSMakeSize(760,580);
        BOOL restored=![self.key containsString:@":"] && [w setFrameUsingName:[@"CuktechGraph." stringByAppendingString:self.key]];
        if(!restored && ![w setFrameUsingName:@"CuktechGraph"])[w center];
        for(CTViewer *other in windows.allValues)if(other.window.isVisible && NSEqualPoints(w.frame.origin,other.window.frame.origin))
            [w cascadeTopLeftFromPoint:NSMakePoint(NSMinX(w.frame)+22,NSMaxY(w.frame)-22)];
        w.title=[@"Graph · " stringByAppendingString:name];self.window=w;
    }
    self.snapshot=data;
    NSToolbar *bar=self.window.toolbar;
    BOOL hasSave=[bar.items.lastObject.itemIdentifier isEqual:@"save"];
    if(hasSave && !data)[bar removeItemAtIndex:bar.items.count-1];
    if(!hasSave && data)[bar insertItemWithItemIdentifier:@"save" atIndex:bar.items.count];
    KMGraphView *view=[[KMGraphView alloc] initWithGraph:graph title:name timestamp:timestamp];
    [view setStreaming:live];
    if(self.pendingGap){[view focusExclusion:self.pendingGap];self.pendingGap=0;}
    self.window.contentView=view;[self.window.toolbar validateVisibleItems];
    [self.window makeKeyAndOrderFront:nil];[self.window makeFirstResponder:view];
}
@end

static void loadRecording(NSString *name,NSURL *url){
    NSUInteger ticket=CTBeginGraph(url.standardizedURL.absoluteString);
    if(!ticket)return;
    CTViewer *viewer=windows[@(ticket)];
    NSUInteger generation=++viewer.generation;
    CTCSVTransfer *job=[[CTCSVTransfer alloc] initWithTitle:@"Opening CSV" url:url];
    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED,0),^{
        @autoreleasepool {
            BOOL scoped=[url startAccessingSecurityScopedResource];
            NSNumber *size=nil;[url getResourceValue:&size forKey:NSURLFileSizeKey error:nil];
            NSData *data=(size.unsignedLongLongValue<=64*1024*1024?[NSData dataWithContentsOfURL:url options:NSDataReadingMappedIfSafe error:nil]:nil);
            __block KMGraph graph={0};int line=0;
            job.progress.totalUnitCount=data.length;
            BOOL ok=data && !job.progress.cancelled && readRecordingProgress(&graph,data.bytes,data.length,&line,csvContinue,(__bridge void *)job.progress);
            if(scoped)[url stopAccessingSecurityScopedResource];
            dispatch_async(dispatch_get_main_queue(),^{
                [job finish];
                if(generation!=viewer.generation){kmFree(&graph);return;}
                if(job.progress.cancelled){kmFree(&graph);CTCancelGraph(ticket);return;}
                if(ok){[viewer showGraph:graph title:name timestamp:nil snapshot:nil live:NO];return;}
                CTCancelGraph(ticket);
                NSAlert *alert=[NSAlert new];alert.messageText=@"Couldn’t open graph";
                alert.informativeText=line?[NSString stringWithFormat:@"Invalid CSV on line %d. Check the header, readings and increasing timestamps.",line]:@"Choose a valid Cuktech or KM003C CSV within the size limit.";
                [alert runModal];
            });
        }
    });
}

void CTShowGraph(NSUInteger ticket,NSString *name,NSString *timestamp,BOOL live,NSInteger count,CTReadSample readSample,CTExport save){
    CTViewer *viewer=windows[@(ticket)];
    if(!viewer)return;
    NSUInteger generation=++viewer.generation;
    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED,0),^{
        __block KMGraph graph={0};
        if(count>0 && count<=100000){
            graph.rows=calloc(count,sizeof(KMRow));
            graph.cable=calloc(count,sizeof(CableRow));
            if(graph.rows && graph.cable){
                for(int i=0;i<count;i++){
                    readSample(i,graph.cable[i].value);
                    if(!cableNativeRow(&graph,i))break;
                }
            }
        }
        BOOL ok=count>0 && graph.count==count;
        if(ok){
            if(count==1)graph.minSpan=1;
            cableProfile(&graph,0);
            kmReset(&graph);
        }
        dispatch_async(dispatch_get_main_queue(),^{
            if(generation!=viewer.generation || !CTGraphOpen(ticket)){kmFree(&graph);return;}
            if(ok){[viewer showGraph:graph title:name timestamp:timestamp snapshot:save live:live];return;}
            if(!viewer.window)CTCancelGraph(ticket);
            kmFree(&graph);
            NSAlert *alert=[NSAlert new];
            alert.messageText=@"Couldn’t open recording";
            alert.informativeText=@"Check the sample count and timestamps.";
            [alert runModal];
        });
    });
}
void CTOpenGraph(void){
    NSOpenPanel *panel=NSOpenPanel.openPanel;
    panel.allowedContentTypes=@[UTTypeCommaSeparatedText,UTTypePlainText];
    if([panel runModal]==NSModalResponseOK)loadRecording(panel.URL.lastPathComponent,panel.URL);
}
void CTStopFollowing(NSUInteger ticket){
    CTViewer *viewer=windows[@(ticket)];
    [(KMGraphView *)viewer.window.contentView setStreaming:NO];
}

void CTStoreWindows(void){
    NSMutableArray *ids=[NSMutableArray array];
    for(CTViewer *viewer in windows.allValues){
        if(viewer.window && ![viewer.key containsString:@":"]){
            [viewer storeFrames];
            [ids addObject:viewer.key];
        }
    }
    [NSUserDefaults.standardUserDefaults setObject:ids forKey:@"graph.restore"];
}
