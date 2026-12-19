package com.github.tvbox.osc.ui.dialog;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.util.Base64;

/**
 * 选集焦点背景：直接裁自用户金色参考图的高亮行（去数字、透明边），
 * 二进制无法推送故 base64 内嵌。绘制时左右圆角/发光区固定、中间拉伸，
 * 保留参考图的饱满金色发光与圆角。
 */
public class EpisodeGoldDrawable extends Drawable {
    private static Bitmap sBitmap;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

    private static Bitmap bitmap() {
        if (sBitmap == null) {
            StringBuilder sb = new StringBuilder();
            for (String part : B64_PARTS) sb.append(part);
            byte[] data = Base64.decode(sb.toString(), Base64.DEFAULT);
            sBitmap = BitmapFactory.decodeByteArray(data, 0, data.length);
        }
        return sBitmap;
    }

    @Override
    public void draw(Canvas canvas) {
        Bitmap bmp = bitmap();
        if (bmp == null) return;
        // 裁图四周带透明发光边，整图拉到行边界会留黑边；先裁掉透明边，
        // 再把金色选框整幅拉满行宽行高，与其他行完全对齐。
        if (sTrimmed == null) sTrimmed = trimTransparent(bmp);
        canvas.drawBitmap(sTrimmed, null, getBounds(), paint);
    }

    private static Bitmap sTrimmed;

    private static Bitmap trimTransparent(Bitmap bmp) {
        int w = bmp.getWidth(), h = bmp.getHeight();
        int[] px = new int[w * h];
        bmp.getPixels(px, 0, w, 0, 0, w, h);
        int left = w, right = -1, top = h, bottom = -1;
        for (int y = 0; y < h; y++) {
            for (int x = 0; x < w; x++) {
                if ((px[y * w + x] >>> 24) > 24) {
                    if (x < left) left = x;
                    if (x > right) right = x;
                    if (y < top) top = y;
                    if (y > bottom) bottom = y;
                }
            }
        }
        if (right < left || bottom < top) return bmp;
        return Bitmap.createBitmap(bmp, left, top, right - left + 1, bottom - top + 1);
    }

    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }

    private static final String[] B64_PARTS = {
            "iVBORw0KGgoAAAANSUhEUgAAAU4AAABPCAYAAACEeCx4AAAlKElEQVR42u2d2Y8kyX3ff5mVR1V2VXZVH8PdnuntmZ1dDUU1l/Ku",
            "JA5ML1ekDq4A8kESJEgPejVgvehdFqC/wrIBS/aTBT3ZgAEZpAxTlghbli0JELWURM0O5+iZ3uV0XV1HVuVRGX7IiqzIqIjIyKOq",
            "q2cqgEZn5REZGRnxye/vF7+MVMIw1KGkFM7ap+NBr141NadiNsLw0vfVXb20/LdpNUmduYdhxbxY17kSbWZ+Xnq9dJsrqdz4/GXk",
            "l+VakOLoCrL8oudMy4e3HSnOUv9MK0/ec60rsdpUvK5y8FGhe6uqPgCAUgSc4ax9Cpcf3wcAUKxXGJDh5GZUq7Xn8TKr0sNJIy2r",
            "2fTypJQyIa+Z7A1GP15PLIezUStqUPXe4r5G6wAAlF4QAACglqbR69aZgpG71vN1+07peU6mM0MBFCJQVLyuVq14eJt0Xfigazr4",
            "gQ/cPudOPTCrRrwMAMu/jTEX8K63s/QAYe1P7kdvZ+UBAOB4YXrzDSEzT/bsSRMAoDuo9fEyqK2LRqMyBgCY6K892Tu69aR5+/S/",
            "gnHzT2kgyrCwEDiHvQf3d1DnVKkGt5Hz6Skgr4na/QYAwExzjnKRvGG/wJ2S7KRLjBoObuB9IZjWAQBAq47I7Yl8a4YTTjyLt06t",
            "Gc4yBz2LXE8fX1py2/bSuR2nUoqCCvoqAIA/ih78leZhOOtfqKU9K/r98uE4TPL4RaAj1n7abKQkqrE/zXW+0Wghigb+LPexsums",
            "Lz5GCT1AqsHdlpYGTgi2pcbLZabLkp9bA2e1z96jigsVewcAABr1KuxYGtx6+y2wb7xzdviZxo3Wwc1Huyef+e/q/pvfQmrrXFaJ",
            "ZgInpjFWmF6Ibhvw/DToPf5i2HvaAgAgO6Vsp1KbC1E0Dg/CHbWtkr/tPSWpxubnqDQPQwCAQRcBeQwr0flunFjNCKBgGIDW0OLl",
            "mZddGXkTBP1pAM2qBv1p1ICb1ShP/HuVAEl0IAJYZF71us7N2w3krtl3I3j0XSVHxw4LwwTDwba0lYPCHy4eHmPD5O7XdwJ41dJN",
            "bQZ6owoAAMctDRr1KnzpCyfo8LP3YPfmnctw953/ZN997w/UysFHnY5X3983RqWAMzbJw2dfBwAYPXr0z6edp3Zt8LEKAOB2BszO",
            "adTSG2zFSBdzJCjwMk+liPIg9yXzBACYeQ5UDGtpPxpM5n4kEslrxtdAHyub8DlwPpPLMb/hE6CjIcdaVxRsAADeOMrT2NESv9te",
            "AAfG4n60vezX7lAdOURT6LsK3NrbAccJoDtd0AmpBld5kaCzLVVacbHgVybk+i6Cpqkkfksfew0gN5g/nGxT5W5LS73JYr9WTU38",
            "FqVWja+HWOUhAWpbGhy3VHjzc5+Hez/xL9zX7t76u9qNt/+Dunf/90XwlAan7zx6Z+Z8+qtYYfYfPmnVBh+rL9pjponE6qj1ejZv",
            "AFY/GBSkGrrR0pfA7E1Q7htv1JSl41nryG0AAC96fqKcmTsUA3C4nsqAHSud96bx/bD1Svy7SHKcACxLSwAwRFPo+WaquUmCEC/n",
            "NTHPegEBTm0l5iANveuq3gZuGINFBDcWwLKA7apSq6YywRnzxdKgaSpgWxrsmgCv3ajD/a+8A7fu/WS/fvf931b37v9+IcUZdD+5",
            "F4SPf8OA56feD/78Q//xgxiYdOcmO6EsKG1dzp1Hmm1ZIcwCU979abjhctFmpcjMzKr02l4AR61qbNKS9cAqQ1nwxSDseIgLQAw7",
            "WgkOnBAa9SoMR9nBTCvAVZu4WBH2XbRRIJRVayLA8ba9KumkqaXCE5vvtqXCj/yzd+D+z3zQr999/7dh963/Q/s9MTSF4Ay6n9xT",
            "4cn7qP/J1/z2n37Df/xAPfu4E3fIMtQKD5AygONBd+DP4m0YNrKATsuvTD/eUau6pALLVptYDdLrWDCkgUgrRHLQAitDFhwx+HbN",
            "dBDalpbJTMaKDzd4EnoyZm+Tcb4yYJkFcqtKvUm4BMvroA5XqTrp+mGBFJvvGJ4/9uM34b2f/aV+4/Nf/V2l+t6/BQDApnsqOLFP",
            "E/U/+Vrnn779jd6Th8qs01ZGIz/u6DxFwvNB4Y63bygJ047VsS1Lk1KfsiqV5Tbg5SHaTqvNIn7ELKr0rO/DcVOP66c7dWGvai7V",
            "01nfX4IfeV9YQOT5CWWUIQ+O7LyTwKQBidcV8Qmu2kdYBJAssPH8dCLYbZVkcZDSZjwNz5/76im69cGv//XOm1/912TYUio40fSv",
            "/xUaPfpa+6/+7EMMze4PJ9D2giVg0h11OJrGIRE8Hxa5nU77RnJAqeOheJ0IqGnALVMRZ/a/EeDLcgwvPIW1Pi1cBUMR170IlKRq",
            "5A2e2Cl1zVKW5Lo8QFy3Kc0DJQ+Cr7rKu84ApeH587/yy8O773752+rx6b9X9Lf/hIbnUutH/oOfh3By0/vBn3/Ybv9QhU4bRiM/",
            "hmbHQ6CEHmC8nfXCeSebAlJNANWEgePOwYhACcOl5UWHnSY6MlINphmJz9mduglg7Mw75HjeoaYaSvym98Hw6noI9ozsISo0NOm4",
            "PJw/hp5Vt2Kodb1FOXYsLS4j6SNkmcO2tQxJ+vdwNIVGvZr4vdjXBCV0YwBeuiHsmtH6geuCphsQ+MvQ1XQDxiGApkO8nQRfFt8j",
            "DUxSUZJmNGlOrxOSRZQkDdAtNK9PIgfJngcVuA3RIOMxaPD3/+ObjWY9+MZnbtTPZ4w4T4020b3L9peVR//vF/zHD1R4Gvk0z3vT",
            "hG9s4IRLSiT6TcsTl+iICHbUZTXTqBtxR2/U2SDgqdMx1bnGjM5GriNBN3YgATByGf/eMxQ46/tLgD5u6tCdw5wsFw1SDEmkGom8",
            "yWV8PBuO07kvkYQQAttSYDiaxuZyVI/RtuixaMJg4i7dA9a9YkEzAl2Qa3SaBCPPB8lSmxiUm2Rey5rg23R9Eu0mIeH5uOfD7XnU",
            "zmg8gvbf/KW6c/unftK62/tjqBx8RJrqCXAq/pP3DXh+2u784Mf0YQCjkQ8DfwbPuvO4QtWIO6yMwiDNucD34JJhDj7rkOoIgRKm",
            "O8xYYBWZs6xBDgxKvB+5jOE2nodwOiOHDUjVSC3D2EkvI4YhSzGS1zscTQFUM3EPLl0AuxY5G50AMUGYRRXalhb7G3nAZA3S8MAo",
            "giROWG1uIjB5Ay1bYK4/OX4Ill7OuyyiGNAotE0D/dEP4eDx/33Xuv25u6ADhGGoL5nq4ax96o28m7P25IY7nSntH0aY6/QvCfN6",
            "0WGzmmqkesEdk/aTLVQSwKW7gIddixTUrrkMUKy6sEkaKddqQqklfXkRhEjVhwFGm8q0EhT5HMl9SfMbb8O+XfJ4XKcKAAxHkBil",
            "xkDEZvaiPpYfLIOJC05gCKHJG4zJ47/M4qfEQGwK8rwOKnMLyuLQAwAm+PA2OpUFSd79ZMGTtJguBgh6Tx4q++dPv6qcnHyHNNcX",
            "EzeEvSM9GNS84adv1TsPlE9GPjy66MLFAC2pRFlo0j4x2vRjrWN1WidAoOkGXLpeDNJnnelcablLbgIMmXEYgqUpAKpJlStStkg1",
            "wbbYqpEGXKPOdhew1C+5P6keMSjp/RcKPqnmyQcJywdJgpJncts5BsxYgziyYT88GK7LZ7kJoUHbxAcjqRp5wMyiMMtQoaS53ncC",
            "aJp63F/PPn6m3H738ZvmrZ86hEqkOgEA4jOiYecNRRvevXz+aBe/8mdqFtenmaZAWJ2MB1x6PQnWgRNA4HsJMGCgOIG4Iwe+F+/j",
            "BGiuzBA4AUq4CliB2s86Uxg4KN42HE1jt8JwNBUGd9uWGivNRr0ag3Lx4EGxWibrVTasB9cJvU700JK9F+T9S7ufLFjivzSVWQYg",
            "aUiWbZ5vU3FgpsHR0lUh+HAeOB86vyLQ5N3nvoviN9E6/Us4//TpZ1H46WcTwkVR/gwh9IHihei2fvHiuOk9Us6mycELrODozsb0",
            "Xwk6G3vQgA9NWjnRIS6B7zHdAEvwhIU6C3wPNN1IAJg0he2aCbalgKYbc59hUt1heGLVS7oPhqMosmAwvyF2LfJdDhwEgzkUx6EB",
            "EEb50tfHG+Em90nzP6bFS8pCMI+qvAolWbbC5Jlw25RfZYqgSZrwMsesO10MEHjn39fCfvutymsEOBH6QAln7VPTmsFwND6ezSep",
            "mI57MBrPAMCUhqasIiXNPnqgQcZ85AGBZ5bKDphgWDpz9wQJW5b7AEN3HIbEPq7Q9ygqC60iWa4N2Tri7Z8XmrSKlIFmWWBdp/lN",
            "QnOrPLNDUkYBsvydWaBZ5iCRTDrv9pS3teFdct3CVHc+PTXQmT3zHBiNfOh6Nei7yiLEhdH5yI5BmmmkuZZm0tOmIQlUGq4iQBR5",
            "p1nTjViFkvDC6/E2vI5WruRyHmgvDZIRCruMd7VpsztPWkV8JQYi+Z+EJMscL8O83gJxm+i2kNbO0MWL43DWPo05kGjIXQQBMStQ",
            "NBgijsETApIR2JxFmSYgzQiclvXbscx3FgjT9qHhSCtJeoAr7e0Z0froXNkhRdYdPaDDuncyo930PmXB0zYXcXQ0MFfdUbbwLE9t",
            "5lV/m2Ka89wzs8EYwGrArLs8zaMGMP/mTA4gZVErZGfjdURyfZkDDCwfKYG/JYgtvymDgbhQobR/lXQhYMDaVnod8ia7zRKPKRNo",
            "njbJhSiWclW+zDIBSZvYWz/l9QNp2a6DvOXAI+vnMxMq81DGYOQmvuWhAbA/2IQTGZC+NNiTErhMbieXeZ2VVKhMwFJqSuSzo9Vp",
            "1hAqWqUuwJaEJa0qbUuD7qWTkgek+i9ZPmX6mtMUOMvUvupEhn7QSrOoYsD5sWbGwXBlvUvO23+b5IBEK0dZJbnKAaEs0MzzkNUA",
            "oq/aIQDYUdsqfrvnrO8vvSWURXmwoFimkmEBkzXoxAItDzgs9cdSqrz4SBH86HxkwoHSwJg1XIh+aPEefGX4M1kzg9M+zbKUJ274",
            "vHzSOoZo5qJXCaJpoT4sGLEGeHjQYgE2S0A8bx+ZcuZ2J1nsvBZrp9EHsPDM5HhGIhxu03dRNj9lzk4ngm1fAjaibayBpzTXhIwi",
            "TAvLYkGULhdrMIz1v8ioOGswj1fvRc1z2xTPwn2V/izeelqZvmqpKHCu2kQvu02IXh7hbrEsDaC7HJS9iveK8wCYnkknjynKM3l5",
            "ao9lLmc1mdPUpsyEGHnrkOc6WaVZ/jJ1pC08yz9+E2M3pU31VavIdYJUZhAkq1KV3T+L71HGFC8TmGlqPg8Ui3yga1XAy6oUt/Nn",
            "blNamxab6huUZNVjFpMyq9+OZxaLYlBlFGsev2SWBwnPl7yKh17emMtVJRE0t3DMnuh3zF8mxViK4hyMQ6suCZ91qM5V+EdZ17DK",
            "keasKjbturLMLrSK2YboJzEewS5rVDwNfKs0vbeqsxzAppnpqxhFL8OvmntUPQGWqhbPdG5bKlwW6BjkyGoWGbwu8Ob1jW5CWqfb",
            "hDUyXrZSzPPmj2yDJ/fbfrMnH5R4gMoKLvr99LzqdZ0DUayPNUbUmDnxKzF4VN1xgkwf7xJ9mF60flOAk/bZhlUF58u6GdZ9TpFZ",
            "vm4zm7dvHp/mVn1ejSLNAuGsqrRowHtuU30dHWydirNs8563jaVY00b7ZVQu/ZZVmYM6mwhNEmpZAUofw1Ojok/mbkG5fnjKbBfF",
            "g64TlqzPlaeeVeaNm7SOJZrE4TomWn3yYiR5r5ZmgZ/oVdVVgpL8KxuOeVUnGWuZV9GmQXML0fUDlZxr87oMNjF74nlvCpalgT1V",
            "AXp81VVURW6iAl2VG0DmONHgmwia646tvarEUpEysBVBeWuarz6RJrhIVfJe3eQNKuFjy1adrL6m1U05xfmsO17ycbIyLFuR8Gb2",
            "zqt+VqFqsww+YeUpM8OQLGDzlidP3edRk0VVZRYFSKvQsn2e21Q+QEXbZV/BXIWJLhJywSj5JpBKfvIyKzCKKkZeRxWN4mbp2Jvg",
            "CsBqsGh85XVQlBhaRcKK6GPT8iJfjyxiym/T9QFs2YluM7ivkV93WFKcYRjqdbW3v0oll/aGCa0oZYC66cCUNbM3JRWtMwytdYKL",
            "BVkapDzIbtP6Uh7fpehbROsCq+gbYKk9mpzVh/SlyU4JVvS1PNZkt5s6Qn9dlWIZD5qrAFLa9HBXWbZtKk99Zv00R1ltl/4ceQKc",
            "qqr6/Rf/0OG9OTQQhMLw4ElDTgREmQ4tA0nRvvR5VgXdqwR63nNft8gGckAoS8hRWkd5laeT23TTe5UKU/ahSk9kLDTVeXPRlaEo",
            "s/oq0waM6HLIlqHM8CgeuFiDQ2Un1vWnuT7yXEtZ+xcNK+Jty6suy/DPbtPLlUSmurCVyL45tE6VxZrnkYZE1s5Ow7fsT9GuapIN",
            "2XoSzY3J2iZzP+njstbNKgDFG12XhTT9auYWoi9/ErUNkanObBmsSPksavAqU5ZXPnlqVQSOsq91EweOZO7ppt13EYxlZk1iDWxt",
            "zfVtyqw4rXr0pbG9XUu6k6+jocn6RdPWZ/GfrjJd9eDRJgKQblNZJwDJM5O7TNjTNr18Sfa+SgXAj0Y+qGgCtqVm+triqhsXz5TG",
            "ZqOsiZlXQaad47oMtLBgSZr1RVwwWT6ZIbNfVpM5z/5bOG4TywrM5eMMlVrCx8mbrbxoR8va4UU+zrzgKjpItOmqLQv0RFEQMlC8",
            "zgpWFN60Ndtf7sRq18JwJACAUdhaCkcac77QmPZedFmffF2VqisSWM/KY50PjnVBkrXfKkKtrgKwPFVJvy5KhySlHbdN1zultW/m",
            "d9VflidGno7IqqyspuZ1m6yE9V3zIuFK9AsKq3DHrBOqoolB6G2imM/tpMnXW3EmFCbl42SC86hVhbN+9Ao7VprxJ2oZarOsGcLT",
            "TMW0pwKvHDLry67oTfDTZBl4YgGL5RoRKXaZdlDEx7wuJZoWK8oz6bej8i9HkvmIIhOcA38G+4YCiqWC7UZmetNUUr+VU7SzyBwv",
            "azKmhSUVBfymJ1loZo3hzKrGZe4Xq31sKmDTlOg2vRpJ+F31jocAYFoKUEQKUPTqpqyJuOo3Xa67otxUE6iIq2RTUpYA+y1gX44U",
            "tdCK5UG1HstJW6+A4wQwHE2ZHbZIJ5INRJfpUNfVx7hORfmypJf1HtMzOm3TNVKc9o7qhIOkqW5ZGkB39Q0/z+t+L7V/5RWZzT1v",
            "GyKtC/orqrKug1WZ7qwZ6WVncJKdoGSbit0nVt2KmNM0kbypbusVGIEv7NyvouoR1UUZSpD+mqXokxoygKX3eRnuG88qyfLApUFb",
            "VkQAC4oyM95vJxhZPzyz1rVUONLAn8XLURBocoCozE81XIXCTINSkQcF6zPCsrBlfeAN/+Z97VL208E8iLLKKnMNovpkHcc73zoU",
            "Nsu/LnIFrXMgKm0En1ajLBW7TXIp7ftTZDu15//1eZtghiOFFfOCpThtS830bfWyzPd1wlP0NUoexGS/cS4LXFwW3vmKqFtZn3QW",
            "gImuK+0Ty+SDQPQAKBOmWaMwrmJEXxQOJfqdBaJb8C7XpTC8UTCtpvRID/n20CaayqKOJquCZKGYdYBMZv88g240hLLAkQdqXh2J",
            "9mfVvSwIZRV22Qo0q2m/bpDKKiTSb8f7CuirrlDzuEBEr1smwImCxsNK8zC80XqqjkaRfxOpBiAVAYCb23RdJSxlTcFVA+w6pbR7",
            "x7v+rOvLqPtVwbOopcOLKy4bqLLQk9nvVQVolk9KNy1NKvgdYB6OpFYOPuIrTSWmrz3PGGfOmtm8rNnOcT7kX9kqTzovQWWS9ZFl",
            "W9r50o4jt+c5RxnHriIVBeW6H3w8X2lZccVFpsWjB52Khj1dt8GrtME6mXtkahZU9g8QzUnukeRkxo16tdQGLAIhqYhYZmOWjpEZ",
            "thxg9V0kBRgezPJCTgRksrxpb3Rlvj85gF8WgEUPYlrB8h6uV2U15AHmus1/GQDyALvJirVoeck2YxPLMQfN13/ANNUVY/cfyJ3P",
            "z6Zw3NThrO+zA+GJDisDQdYAiOi4VboBWLBpmkrsx00DVhrMRNtJCOPluB4562XPnauzWxoABKn50mVkXQuzbUgsZ23YeR6eV+VW",
            "Sgt1WvVsYqyUNutTnklLWL7WVYOWPKfMTFZpCp/uR2QMp2LPdDY4LV33lOOBuf+gCb0OHLWqcN6LgIlUE7CfMzHFnKDxs0ZQy1SL",
            "RRUOd37REgfB8Oz53UtHqD6Xb5hYoZJPRFFZZa/Fpup6wJhSkFUOUTmzqG8egItYETIRD2kDikVhmzb5SZbJUVahzvL6T+lRfV4c",
            "KitmchNUqww04331Cty6s6ugoPGQCU6o2A936jtnDkBzuWMpoITJGZHTOuUqzSUMbPJi08oj2k5vsxllx9vxtoETJJZZIMKz57P2",
            "k8kHq+As0ONdG+8c5DZeGVcdUcGDLguiLBVchvpclzLN8u7+qiEq+42mMv2iaW9WZYE4S2Wm5UfXP82pRZtXQZ+3tUrzMNTqqoYA",
            "QFVVP6k4keUrhzfO1Gbz8zdaAxiNfDgwNIAmwFnfX1KdvEafuTFLmm+szkV2aBoAPDDw1BUNGAAATTeW4MfKx5Z8SLD2y5MPnchy",
            "pp03i1rl1REPykzfHedYVh60spUZIJNtb6yoi7TojFXGlmaBbNbvY12FvzTP2zg8RcuDIUv50uflvRkkfq0y2c52TWymK7B78jrS",
            "G5/9Xmje/mOFpTj9wOto1msfVZqHH1aMtgrggLGjAXgBKKEHtmUsqU4ZEMrCc9H5sndmWVhlBVeW7y2VmWgQpoExrZys4zXdANtK",
            "hzu9Hw3LIvVP38M8ypbnr2Y9zGNLJafLKC3ud1Wmf94R+k0acCpyrMjUz/Oaq+h+7poLtXnncA+U/Xsj5fDGGVJb50xw6tad76Jp",
            "90tq642e1niwf+ugBs/aE3ADB5omgp6PR9enMTx5Ci+L/xF3FtwZRWZtFhM1C6Ro+OyaiwcEDsW6dJNBsUg1YTBxE8cALCIQnnWm",
            "uctEQy7wPWZALvkQI8tJN4RLN5mfXYt2HvjU7/n12DUTnADF5Ugo75rJzmviZgeCxH3lPSDJ9pE3dCtPNIIsWDdhPgBe4L4ooP8q",
            "BqvKUqh5Hjhkezhuzcdi5mqzXtehWQ92lPqdbylUyGayNVbsh1rr9l/27bc+rO3+o1qfBrAXAowv66A6wXx+ziRYeA1fZJZlVTlZ",
            "0q4ZQU0JXSmwBL4Hds0E246ANxxNoVGvgm15c0AacyBCHF2A4WhbizAtJfTifQEAbu1XmdEI+Fi8jQYyaz+yzEg1wbYUGDgIdk2X",
            "CVCcZ6MelYGGf8NS5mWen8tSlsq6o3oAJgBAVA+XsDgWWx67JgCELjTq1TgvWaAXgWvRtLdrQffSSVWmZQCVNUh6VWAVzVBGBvKn",
            "fYlh3Wo2j6JMgyYd7E77Nu8c7kFl/wDtn/zo96BiPwTCv7kETqS2zhVTqdh7CvgDDaYXDXTTBuWfLoeJDo07o6gz8Bo8a1CklEZR",
            "i4CyUCRmDBakmjEsGvOv0mFADkfTeBsJLBKC9DY60dCk68q21KXtEWw8AAiZ21nmA7lPdK3VxDUt8l4usxJ60Kgb3OuxLRVsC2Dg",
            "hGBXfUBqVL6BE5WvUTei64SF5UEfv8jXmN8DFNdt9AYari83AVlSrQ8cxFWvpHUg48/mKVSeayPNv1pmvCxrMOoqwcqb3jHtw4Sb",
            "qE5loMlikm2psFc1wdQ0qNd1aJ3cRcrhjbPA1z7Vdaotkj/UysFHSL/934w7bgMA7u/0PlZmnWEUmgRTsOYq8FmIG14YTwSSVVHg",
            "wmIzkPxvaQqAtlCN2BxU5upGBCu8zbaMGCzs86sEBCA1T1HCx+xYWuLroBgGou4msx0AIEuXZV0H77pwmUlljYg8bGuRF5kH7yGy",
            "DPfFshJiFU8eO008ZEA1lxQ4tiBI9cvy4dIDe8n7LXYVyfpTsyRWPC5LhZLzB8RqaEPmZS3rUyq8JHITyMTA5n2Q4XuJ2wxuc5al",
            "wVGrCsdv7YN596Sn1O98S6/e+S4AQBiGemJUXVGeVBA6mQEAIP3kO0oDQG2d37t152Lf03x4MGon4jr3qiZ0p25CZeATR6PvC1Wx",
            "aPSsThapxGcdAEtTYnN5AQAVAEIA4njcoWkQkLBIg58SJhUHDvRn5YW3HTd16HoIxk4Ax83F4wdvi81AI1ruegj2DCXehz5PtJwE",
            "GMDis8wsCLP2w3nh8yihB1bdgj1Dic/Fyhv/3jOUuMzk/mNH3ADpPGUeOKx7RqtWpC6U9ELxRuvwb9INcekS7pa5C2MwcaOHr8D3",
            "mjZolRZCluaWIjsnHT7XNHXm7+Vj2YNRImV63eZcTZvIvKwZ1HjAjHybauzbPGpVYffkdYTufOWy0vj8HyL95Dv4cUma6koYhvrS",
            "WbznX0HBo58Zfu8v/qXy6NtNtzOAFz0fRiM/hicAgEP4PWkY0Z0Fm6z0et5xTN9U1YSOh0AJPbi1txN39n1joQS6Uxf2qiZYlgZO",
            "SuOxiMpznCD+TS5fdRKVhbWtSNnz5ofrOURTqO/UE+tEqeOh+AHBe3DwrICFel3ehv21omkR8/pcheopxVVAgpaOQ+a9ebXpKctU",
            "hGn70hOm0Mtps1qlvUZMp+OWBkg1Ybfqw6GtwK3GDFoHR3Dw7hfD/R//+r9RDt/7j/Q8HhiebHDO4TnrfvT18dl3f4OGpzeOKqDt",
            "BXEHwUDL7bCfw+5Zdxy/6oQ7oRs4YGpW6Te9XtdhNPLj/3mPp9fhRG4jz2XrlcQDqOzrYZUt7zXKXnfa9jz3cDQeQd9V4vZBPuye",
            "dceJh2kW3zMJXhZYSSupDMCSUQl4mRXfKhtjS7sZrgqyaeo3jxLO46Lg+pEFbwdiC/n2Xg0qhpeA5sFPfPBNaP3077AmP0oH5xye",
            "4eAvfiv49K9+zj9/ok8ePgVvgqA/DeKOwQKAG0R2Hu4o9G+87mKAYuWYteOywEQDi1xn65VFo5zPcE+uSzz5UrZvQhr4M7D1ylJZ",
            "8fpVnpesU/I3F4CM+8F6uKS1IxZY8cOVTqTrJStURfsOR9OEO4r0wQ8mbuyjx+Fc+DfeBsAenBK9wbVWGK4BwryXD1j7yE4aLgNN",
            "0p+JB1uPmzoctapQr+vw5s/eD403v/xNZfcLv6fob/8JK18pcIaz9qniP3kfjR59Leg9/mLYe9ryHz9QSfWZ1rlEgMvkC5GAAQ+o",
            "WOnRZeJt2+S0zvLmOVdZqpZ8KB+1qqntKmvCCrhLqFXsv6ahK6Ncee4p2VSGspWF7yZOSs57vZY3QYwUMyjYLqbHTEJz9+R19Pq7",
            "X7ms37nzv5XdL/weUlvnIrWZrjgxPMPeEbr8298Mg+6d4OlH9wZdBLXBx6rbiT6N+aLnQ7OqxUq0LLNQ1GmbVcJEmAaJ37xk1KIK",
            "9yYo8TsW2Jz1m568CSpUZpnjWfvg+mLVraZUIUDp4OhPg1wgZj0kZdVykbbJ8t12p24MzH1DSbgO0txXPMiK/LNknDIZgcD6vUo/",
            "Lvmq7FUlmZBGrDAj6CLQTRVMzYIfOW7AwbtfDJt3T3ph60t/YLTe/iPR3MSZwBlXWPv7v2hA9z0Dnp96w34NLr77AQDArH+hhv1+",
            "ZIIMFxU485xEx0qDWdZU3dUBaTXA8K4YFmiNRSUqwQSQVlvrTVSbTcB1cZ0Sq67IdUowiTos8RtptXj9Usdm1HswDGDmOVAxLJh5",
            "Tm7Ak+0Gu43wgzQvhGWhm/V47Gpgua18NwTdVMF3w9iPSwO1yJgBG3qSb9ys+FtjMmo77dMVsteB06Ed1fF+czcON9Jvvx1qb5x+",
            "v9J8798h/eQ7ImjmBicAQKfj1VvK3/wa8i5/VNGGdwF5zaB/fg/cth06TgUAYNCNGveO2i4UR6DXdQi15pVG16qWNcPXtYr96WMB",
            "APIev2lJDfpS99/PCKM8DyYM7UvEr1q3X85gHeneGI38hM9Zxh8sAn5Zlhw5UMeCOwv83PtHxVnih0B9R4HavLovBigBLzrh7UtW",
            "xY4Co/HiWF6ZRb5wPBir2Xtop2VC6+Ququ6/Mdip75xB6+7/VPff/BbPNC8NnKT5Dpcf3/dCdNuA56eLx6TXjLaPWqV3xEq9x5ZL",
            "BrsnIa/J3SajwkylAgCAXDTDv5GLZjLr8fJSkebbyGN5++G6FF4jVVbWuUTLS+dSjH7ivDlTpvsfTOvC7Vp1RO4TTjy5oXm3bYN5",
            "MIiXOQ+lIg87Uihch+ROZ8okMEf4d01zuXVP7he7x+rBDitPev+a5tbxb3KZPKdoHes8/ZE2ThVbZhQAvKMHiftZ3X9jAACAjDdG",
            "E2T8L+vW5/6zfXDvv+TikNSoepq/5+LJ/mB0cQwAYDUadxq76rism6wgywcAQIqji/ZBiqPjfROdd/7JYyXsHSG1da7O3EOkODpS",
            "W+cAAOrMPQwr5sXMHaoVsxEuniS9I7oMOC915h4uAWp+flxOpLbOlbB3JCobfQzruoV+McHxeeq5jHw2Ks0GdwvnUbEfxvmQy2n3",
            "xvGj+xdMKqDVFhIzmCw6M7FesXQ9Poa+N4JtV+7euYKyKY39p2jYeYM8P1kOxVq8GJm4DwAwnKCRsnPTyQtMKcWJd5CBqsy+5AmL",
            "gHrd6YmiVE4QmsE2FWpkiQca8doaqz1kaXtFy5d2juvabrPcnyx1sIlp3fclVpxZGrVMZeJjZCs874W/zI36Ze9sZDsj2wvd/lbR",
            "QbK0G7osr2I722Rwygo73sNZNi/W/v8fUtua15EShdUAAAAASUVORK5CYII="
    };
}
