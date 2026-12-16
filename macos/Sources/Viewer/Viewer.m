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

// A single reusable native window keeps the recording list and BLE monitor alive.
@interface CTViewer:NSWindowController<NSWindowDelegate,NSToolbarDelegate>
@property(nonatomic,copy) CTExport snapshot;
@property(nonatomic) NSUInteger generation;
@end
static CTViewer *viewer;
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
- (void)windowWillClose:(NSNotification *)notification {
    self.generation++;self.snapshot=nil;self.window.contentView=nil;
}
- (void)saveCSV:(id)sender {
    CTExport data=self.snapshot;if(!data)return;
    NSSavePanel *panel=NSSavePanel.savePanel;
    panel.allowedContentTypes=@[UTTypeCommaSeparatedText];panel.nameFieldStringValue=@"Cuktech-Power.csv";
    [panel beginSheetModalForWindow:self.window completionHandler:^(NSModalResponse response){
        if(response!=NSModalResponseOK)return;
        NSURL *url=panel.URL;
        dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED,0),^{
            data(url);
        });
    }];
}
- (void)showGraph:(KMGraph)graph title:(NSString *)name timestamp:(NSString *)timestamp snapshot:(CTExport)data {
    if(!self.window){
        NSWindow *w=[[NSWindow alloc] initWithContentRect:NSMakeRect(0,0,1000,680)
            styleMask:NSWindowStyleMaskTitled|NSWindowStyleMaskClosable|NSWindowStyleMaskMiniaturizable|NSWindowStyleMaskResizable
            backing:NSBackingStoreBuffered defer:NO];
        w.releasedWhenClosed=NO;w.delegate=self;w.title=@"Cuktech";w.toolbarStyle=NSWindowToolbarStyleUnifiedCompact;
        NSToolbar *toolbar=[[NSToolbar alloc] initWithIdentifier:@"RecordingGraph"];
        toolbar.delegate=self;toolbar.displayMode=NSToolbarDisplayModeIconAndLabel;
        w.toolbar=toolbar;w.contentMinSize=NSMakeSize(760,580);
        [w center];self.window=w;
    }
    self.snapshot=data;
    NSToolbar *bar=self.window.toolbar;
    BOOL hasSave=[bar.items.lastObject.itemIdentifier isEqual:@"save"];
    if(hasSave && !data)[bar removeItemAtIndex:bar.items.count-1];
    if(!hasSave && data)[bar insertItemWithItemIdentifier:@"save" atIndex:bar.items.count];
    KMGraphView *view=[[KMGraphView alloc] initWithGraph:graph title:name timestamp:timestamp];
    self.window.contentView=view;[self.window.toolbar validateVisibleItems];
    [self.window makeKeyAndOrderFront:nil];[self.window makeFirstResponder:view];
}
@end

static void loadRecording(NSString *name,NSURL *url){
    if(!viewer)viewer=[[CTViewer alloc] initWithWindow:nil];
    NSUInteger generation=++viewer.generation;
    dispatch_async(dispatch_get_global_queue(QOS_CLASS_USER_INITIATED,0),^{
        @autoreleasepool {
            BOOL scoped=[url startAccessingSecurityScopedResource];
            NSNumber *size=nil;[url getResourceValue:&size forKey:NSURLFileSizeKey error:nil];
            NSData *data=(size.unsignedLongLongValue<=64*1024*1024?[NSData dataWithContentsOfURL:url options:NSDataReadingMappedIfSafe error:nil]:nil);
            __block KMGraph graph={0};int line=0;
            BOOL ok=data && readRecording(&graph,data.bytes,data.length,&line);
            if(scoped)[url stopAccessingSecurityScopedResource];
            dispatch_async(dispatch_get_main_queue(),^{
                if(generation!=viewer.generation){kmFree(&graph);return;}
                if(ok){[viewer showGraph:graph title:name timestamp:nil snapshot:nil];return;}
                NSAlert *alert=[NSAlert new];alert.messageText=@"Couldn’t open graph";
                alert.informativeText=line?[NSString stringWithFormat:@"Invalid CSV on line %d. Check the header, readings and increasing timestamps.",line]:@"Choose a valid Cuktech or KM003C CSV within the size limit.";
                [alert runModal];
            });
        }
    });
}
NSUInteger CTBeginGraph(void){if(!viewer)viewer=[[CTViewer alloc] initWithWindow:nil];return ++viewer.generation;}
void CTShowGraph(NSUInteger ticket,NSString *name,NSString *timestamp,NSInteger count,CTReadSample readSample,CTExport save){
    if(ticket!=viewer.generation)return;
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
            if(ticket!=viewer.generation){kmFree(&graph);return;}
            if(ok){[viewer showGraph:graph title:name timestamp:timestamp snapshot:save];return;}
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
