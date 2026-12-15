#include <openssl/hmac.h>
#include <openssl/evp.h>
void testHMAC(const unsigned char*k,size_t n,const unsigned char*m,size_t l,unsigned char*out){HMAC(EVP_sha256(),k,n,m,l,out,NULL);}
int testAES(const unsigned char*k,const unsigned char*m,unsigned char*out){
 EVP_CIPHER_CTX *ctx=EVP_CIPHER_CTX_new(); int l=0;
 int ok=ctx && EVP_EncryptInit_ex(ctx,EVP_aes_128_ecb(),NULL,k,NULL) && EVP_CIPHER_CTX_set_padding(ctx,0) && EVP_EncryptUpdate(ctx,out,&l,m,16);
 EVP_CIPHER_CTX_free(ctx);return ok && l==16;
}
