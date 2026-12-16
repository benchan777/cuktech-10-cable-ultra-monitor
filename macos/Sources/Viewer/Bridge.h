#import <Foundation/Foundation.h>
NSUInteger CTBeginGraph(void);
typedef void (^CTExport)(NSURL * _Nonnull url);
typedef void (^CTReadSample)(NSInteger index, double * _Nonnull values);
void CTShowGraph(NSUInteger ticket, NSString * _Nonnull name, NSString * _Nonnull timestamp, NSInteger count,
                 CTReadSample _Nonnull readSample, CTExport _Nonnull save);
void CTOpenGraph(void);
