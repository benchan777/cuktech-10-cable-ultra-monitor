#import <Foundation/Foundation.h>
NSUInteger CTBeginGraph(NSString * _Nonnull key);
NSUInteger CTBeginGraphAtGap(NSString * _Nonnull key, NSInteger gap);
BOOL CTGraphOpen(NSUInteger ticket);
void CTCancelGraph(NSUInteger ticket);
typedef void (^CTExport)(NSURL * _Nonnull url, NSProgress * _Nonnull progress);
void CTWriteCSV(NSURL * _Nonnull url, CTExport _Nonnull writer);
typedef void (^CTReadSample)(NSInteger index, double * _Nonnull values);
void CTShowGraph(NSUInteger ticket, NSString * _Nonnull name, NSString * _Nonnull timestamp, BOOL live, NSInteger count,
                 CTReadSample _Nonnull readSample, CTExport _Nonnull save);
void CTOpenGraph(void);
void CTStoreWindows(void);
void CTStopFollowing(NSUInteger ticket);
