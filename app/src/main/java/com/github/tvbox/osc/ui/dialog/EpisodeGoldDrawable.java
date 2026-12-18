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
            byte[] data = Base64.decode(B64, Base64.DEFAULT);
            sBitmap = BitmapFactory.decodeByteArray(data, 0, data.length);
        }
        return sBitmap;
    }

    @Override
    public void draw(Canvas canvas) {
        Bitmap bmp = bitmap();
        if (bmp == null) return;
        Rect b = getBounds();
        int bw = bmp.getWidth(), bh = bmp.getHeight();
        int side = Math.min(42, bw / 3);
        int destSide = Math.min(b.height(), b.width() / 3);
        // left corner+glow fixed, center stretched, right corner+glow fixed
        canvas.drawBitmap(bmp, new Rect(0, 0, side, bh),
                new Rect(b.left, b.top, b.left + destSide, b.bottom), paint);
        canvas.drawBitmap(bmp, new Rect(side, 0, bw - side, bh),
                new Rect(b.left + destSide, b.top, b.right - destSide, b.bottom), paint);
        canvas.drawBitmap(bmp, new Rect(bw - side, 0, bw, bh),
                new Rect(b.right - destSide, b.top, b.right, b.bottom), paint);
    }

    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }

    private static final String B64 =
            "iVBORw0KGgoAAAANSUhEUgAAAOEAAAA6CAYAAABGSj6WAABahklEQVR42n39X6xt25bWh/1aa72PMdfae59zzzn33PrDhQJCJFOA" +
            "MYEqRAJGIiWTyIosRy7ZUeRYkUOi5ClKHvKYdz9EimQpL3lIlChxVFEUiGNMIAIbR8hVlEFQKhWmKKqgqi73nnvP373XmmP03lrL" +
            "Q+tz7n0Kin11z95rrjnnGKOP0Xtv7Wvf9zXhn/9H3vnbAP32t9HjwM5PaP6S9pgvbMab9pS0PdEr6LZtevvcDiS7nNvBdr771Tsn" +
            "BwDbbznoCWwbnCds77wPYNt2OA/Y6n2c673Adq6/1/ezHZzn7XPru8+9/n1747m+e3t7XuwHHPs6l+Pt953Adrx93+287gfd62U2" +
            "9ne+8gSOr877d53s3E6Bd6+NnfvJnbBvGwdwcn7t9G6n/Pa4t3F89e6FAdvbn8766X4JrwBese/1+ftZHOtz5zrmfeDe3hfW9729" +
            "ggPYebXV8dbQc57n/Xp+63/ffse73/D15wMOjuPtT7c3fHXwzvds3O4U+1bH/a1f8+6t3mE7ds797TX/1uMeHPdHYK/P5DqPlIsk" +
            "QnAlRA5XZaq+nGavpxm+78zvfAcHEoj1/1z//+dOsn/e7wxQwPgYe/+kzcm2x0P3iB5b9syzZ9LypGVr2pk6aAJIA0gEJvRW3zjW" +
            "N/dJGw06zPtr9eu+fmzr9Qm03upv5v0k52i0/vbn+nCDBswJrdWHmfUawLz9HjqT0drtCF8bgH7/ykmnMTr0wf3v+szDOxd0+1Cn" +
            "rf+OBnNOGLerquut85xvh2NQg9D62wsGHlrjmcmk0eakP6yvAnoHWmPMdV7vnCdj0h8e1jAMxpj34eA2NAx6e3j37O+X8DznOqmH" +
            "+kyHOW4nvu7lmHXsVmPe6Pf72OA2SF+7oZ06/8kz43mNeZ9vR3+s67rdoMHXz+9+T9eT0NYdWKfW1z18e49uh58M2vruGp/bPR/r" +
            "M31d12DeP4vU5JlAGz1nH7GJ+NjwfeBTZZynTHmUocf1NGN81Rk/8nYyxjv/5581GX+7Sajrd7JGw95/nz4nm/tlz8z9scV+JLtF" +
            "XsJyY9I06TQsEzNMzBE3wBAcwHEzzMFwHDAMN+7/rtcN7v+t19/+cTCvv2zD3ddKYbi985n6IGbG6f7Od5yYGe5v34/b2w/g95XH" +
            "366hwIZxrrca64Pghlm9w6jj3b9p/c7d6zOb3b+5+XqmDJoZ+MmxBovz5Nnru7atjuWn15g8bOy3Z/B+JHB/+6OvH7ZtAzf8PHG8" +
            "XnfA1tVtxmZWI+3n+pxhW43r+VxjxWZs73z0dtSTGlfbDJ4dN8fX2GxW51Tj4NhmdQ1e973u0Ynf7iW2xrtG0qze//Y7qCdm3dPb" +
            "o1Dn+7WhqL/M6nruN4Z37uu7F7PGd51PHYD1/BlrSHI9UykQreFN2gyR4e7j8HmIbIfOeQyRq5kdZnb23se+fzq/8wGTX/zarvi1" +
            "ySi/zaTU++73IdvLk8394dIjLh7xqK09hOqjjuvjhEtXvWSyNdPuSVNFVbMmchgoosBQxwJUa0QC8HD6bYTUCUAxFCUI3p1/cVst" +
            "14CHgoYCgaGggcc686iIuGsw0Ps6ZC3q11NBdV3sJHoDB42oz6NfO65acHs3vibP7fcKOuqddXit81uv6QpzegdUcQKGEwGqnf1B" +
            "iYCYwe35eD4G7Mbed0CJcQBKe6ilPGYQDGJdb1tHUn277G5r8ObhjJhY1AQIZY1uvR8DG3a74/fbf4yJHwf7vtPZGeprT1iPx5rL" +
            "EQFR5xeAtvpFRKDRGT6w9Tm/jWFMYv3Udc2nADTqFALGDGIoIwLTur9EoH2rs/dAu6KqEEFoh/D1fYbFmnDrq7vWeY1p7OoMfftw" +
            "RazziLcLcOjAQpN6XyKRMTyM7vZgI0JGxjgy4qpDnk/x51B5o1Oeh5zPZo/X3vvxxeWLk+8yb1/7W8NT+W0moPFt7IM3bOf54jLn" +
            "fGitvdj3eHkczy8ltpep+cpCX2xNHyPlYpa7Kn3I7IqqJYqKRCiqjrisRWeFGdFAA9V6GO6btULGOhnV+zTQaIROUhsWgAXhgWrj" +
            "/iRqgNRU1Qzq2Ldfx31iqawD6SSi3quiBAIkgaDvRg0q9Un3ulNhNZaRKAItiTDQoE+HXMeMIAHR+lbTbe1CoKoV4kSA1tYWGigb" +
            "cwQes55JrfdiYFsnTsgYzFzTW6JWvYg1+YJGg6ZIwGCN05qZvTVa74x5cHoFampBeB1Mb4tPBCMG4QFScUQCoQkq9XPUVJ7hbFtH" +
            "ZtBwohmcTuS7E28FnDKZCUoSE2hSx5QgssbzNhFq+XIy3rnFRC1YETSt6w3Vur6mGJ1UkKjnoE5hvl1YZ6wHvZZ5b7UqCQ048LUI" +
            "5BpLjQYhiHqmtpyhYX66KkNETheuOeU5hScReW2qX42M1xH+es7x2oyn1l5dv7p8dfAJY01Ef3c3/Nok/Omf/mn9lV/5Gf3Nn6c/" +
            "vf/+NsZ4cPfHS9gr2eM9RN4n8v1jnu+L6Hu72YvN5CXJhc0uItIthomYSZiaIi7QCJKENETqARd5uxQE1MCt07Fw6nYIaYrMqL9l" +
            "nfY6a813XhB9u4ro+tbbvHPA6kZrKiHrSAkieZ8ouILlfb7GOkmTeigmb49BPYtr7agb52kMGyvsCqKBpZJrMph2VKQ2Eat9VM3A" +
            "J3NMQFaUELjXrvgcA8LZHx/ZmjHnqNAsgkhDxTHVewTgPqhD6NskxOM+2G7J47avUCyYnmAwzqxPiGFqEHA9TkY6u9TC5JlsIjXA" +
            "IjiJrbGv+zFAkjMc82BEja2ZIQQ5E7G6XemCkXhSAwz1lIhQL952Bkf7hjgcPkBAO0h09gejm3GOk/M6SHeaGR4r9Aoh8x631tIa" +
            "QqpD1A0UDGTiuRaWdXkRCRi3DdghyQpHPX2mM0FPS67T7Bnz1yJ8hcqXY+QXEfKFpX9xmH6pU9+01p5e768PPuDkl7++I7Z3dkH9" +
            "lV/5Ff3ud7/dnt7/ah9jXOacLx9aew/8G0l+mE0+nMM/UJVvqOR7znyZ1l+Iy6W572rWW+xNJbQ1kUSRNisf1I30rIfQBMnb5LnN" +
            "qkQFJA3MEFubGkqarCB1rYgtsLr99aCFIBo1abUGT9Luk51WVyoY4kqKQxoqQpIYE0lZx2lIz3pQWDvgmonhyTqVOufIOisNJITZ" +
            "hDOdaYKnoALq67OZC6HayEhEa1HRpkwxOlI7ZoNG5zxBLTEXxvVgN0EELAKzRJsRvnYUW+eTgrcOMtfYGemBR50TDpKTGIq6gyga" +
            "TojQNDGp+5I4EY5ZAs6ldVCDCCTqafSAJrVwSGiFfRG4gcYk0rF8uyhm1LHbDaEJR3qnpeDpqFRElOkgzozKp4Uk50GK0g1coPfO" +
            "bg/0Ltim0I0pQb4Gm9DaJB1ElRSQ8MIGCbIZiKAmRIJIAZnTE1XDFCIFEauQORMJUI2cWROxqboJUyxPj7ymxLO7vwnRr1ro5yL+" +
            "AuyBpts2oh0PaSTyw8dLGZ/t/IAfnO/uP/LObti+/e1vtzdv3mzH8dmj2fZSZrxP5IeIfpQmHzfko9D4KDy/oSLvmfLSTB92Ze9m" +
            "m/bdNLR1S+mi6lYrpWRKhTnJBExrXlpE7S0JafXQptSOmAIqQXoDFRpez72DakJNcVJqB2o46FpxSSRBRdYuq4gE4gvs0pr0JlbZ" +
            "pPhaAh1QBEVikmp1DBIyEbtlhbV7pN/WEcMk8IxaYANShFlJIU0VD0dEiWzMUbkv6RWKKeR0UhRao3XFo44Z7hxjoips2uraSDJr" +
            "PBNjpKMkhjIFMmuhkTRGOMiEabTWmDLw6fh0kIapkZb3eC9R5ukMP2uHGkHbLlwuhkw4hhNz4FkBm6qR02E62a1Cd0nSbxGG1v0V" +
            "ryUthcxcEYghWscIAjRx8ZqxsyIGUSPjIMXo+wVrGyJGa5UdTB/MnMTpeMyC8lMwBY8kBMhEU8EMXZHNmY5FrllgpARKq/OYt0DR" +
            "SREyNFWDVBLvSbqnpWvIuEaetukzms9z+Fcgn2frn2b6pxH5fRf9pGGfiuTnz+lfttnePDy8vn7yCecNA2/vAjEvXrxoY3y2Pz3x" +
            "2M54n80+yhYf65CPm8m3EvlYxT6wjW/o5FVXedTGpbXWL603a62FhvRsqkxUbs9tIlkXVGWWepQk6ybWz1o74UqoRLRWeB31uggq" +
            "Srb6vLQViLqg9g76K0ELJd5GTQiz3tyEzKCZIgkuo/LSoN7YKrdKr9llEjdcCVs7WZrXyigKvXZvXSGx5EI25oRI0nqBQJEVb6sy" +
            "RfC9kQzmyMpzUvC9xkHWGEgTJo7OYGww/URF8GbkzFrFbUUDDukNabfIIBGM9CSaIHSyCWpK0vAmnKFIFP4ukri2SgDEyK7MCecx" +
            "0MtGN4FZiZq4Qws8rRbNFNgV2XQtiE5HKvxf90PpC4QyXJyMxKl7JNOxvfLsqZURaBrZ9F76UX1k04Z2I0UYY8LzrD01HaktDbVG" +
            "+EQaqDSs3QofiWngLhXpatDSMJTMxGvlr3JAGNpyJWs1PooiqURK2qOlj0iJ7tmY3WMiHCH9WXq8UH9+EOQhVS8YbbjqCNdGYuLp" +
            "29WP473gR74MvkNCpaW3Qnz76ivZrtf2aMErMXs/JT5S5GPZ7Ycz+FaQ3xTyg63196TJoxIPXazvaDPNZjLVAmn9lHpoVUyiHniF" +
            "Lrdtd5KqaEhBwXZLyAVpSavMnUQwAW+CpaL4PeS0hMSgVS6TCSKG+pooqQuAqSneRGHVWVNqRVQNMk8yFROQUwo70Ar+bwFvuqJa" +
            "Ey6mkBr0XFmXtAq9IhHtuChps0Aerfx3RCArTEaTJoKghAYZjnvSJJCMheA1UgKfg5mJStKYZA50NDwcyxUGetT3pZCjgJNwR0Nq" +
            "z/S1yxP4kAXQ1EIikXgEipFdiBCQgqVsOC2iNtGa0ojpPb/MXBtGzTNWlkHPhbvp23XxlrqfunL/2/yEAppulWipMdUVo0muhVaq" +
            "kpCn4guNlYCRtehYglidS64qh/cJHqieEHXcCBCrPHGuZ2wAt0AosxZcl6StmCqCAuokMwPikOx9w5qHR/q+2RwZD4o/iMRDtr7H" +
            "PPdBNBVVcZVumqq4xMXHuc8Z0z+44p/9GMGvVU54G4Ku+vqiqi8023uu+qGGf6TwsRvfYo5vqeiHNHlfIl9ay4sKmwWNjKYhImpy" +
            "0SmvJLjsu6jJQtIUMWgKog0VwURRW8CHKtoaunLFpkqa1X2xgqBVauVtGkgrNMsWWFO/r5xKpVZ8UcNEMRVQw7TysJqYDW1SdIJu" +
            "kMKmiclGiiCqmFXYK9JpBppKNq1cVBQzQbVyC6GuJ0UYmkgEnrMivBvkILJCPiHwyn8iyLzlx4lIoBGM4XWuqiTJ9Xolmq6dVjFR" +
            "IgPJJGRDMiAmXtkc4lEhSBpB4KejqhV+e+BzVqgra0KFkhKgRvgkIkl3PIJmjeGTWKhikOCJkUzJWhQzyVBUAk1ZAIwQKpxzIjlB" +
            "DNVG5CRCSFHST0SETCEicSlUM1MqIpKFErvi00mHyLrngZO3xToX+CTJzBqbuCHXshYWhylC3pDYEHAnMkgVdM12wfBIMhPVJLLy" +
            "yYgkPPJ4Pvjks0/5/Adf5fMRKZt627Y5wzdJ7QNpptZlpp2JZEEanlPmDB+qeZrFOcbLya+99hswcyvId3Ye5Iv5UlTfd4kPzOWb" +
            "vsnHMvKbKflh39oHbO2lZDxosG+t2743622opMhFVT7Yjff6A6JTpCXdrOp+Jmjb0E3pKlg2dBesNZoZakqzmqDajGY1EegXTITN" +
            "wPqGqWK9ZnRvhoTRekHrzYzcjM1a/dwNaULvWmhkdmwTmnZaq+TA2kaXhvYKHzdp9GaYCtIaqNG6YE1p2jAVWjesNZBO32yVKVqV" +
            "kyTXmjYLlJNcOQ4rh1shlK+wQAs8CRbI4Y74rAlNFIhDkNqqAlMoFzGrRngrOGlKPVA5iDlJN1IDj0J7k1ylHyPGqMz5tgOwPktU" +
            "rrmO6dMJEk1jxqjzHEFKIiH4PAmvBSZXPpwB53FFVAgxxrzinvfywxxH7TjaOGcsxHtCNqbHSl3WYnLLgD3xkbgkYYaG4jkghIHT" +
            "UxgzalKpMGedo6nWuPdgXAPRjTMHLZUwIcYET1ITlUZmYuq4KOpvS0CmgmijqaX1ZOsvCIe/+/d+KX7uZ/+2/pPPvmyb6pxtt8Ob" +
            "PUuYSLKpxPTwTB8qdjaJQ/t+jZjHccxFPapw1NYkvHDw0FRfjsxvKPGhW36UoR+p+gd7a++3XV8h/mC0vbVsKmnb5vKQIr2lvOjB" +
            "+xfl/Q8f+T2/+9sL/BBCbZHYKmQRrRKBLYTwhpaKCCKKaK2oKpVU2i1+0cQ0UbkiGOprZ1tgjUxF5ppAUsVGsQqnQisPnNpwSU5b" +
            "EHUIXRZ4Y4lkp+mi/amgStUlW+V8mlIQuaxyizgqikiiKjCq7hU5mRGM07GuBcZ47VXDHaXVzjUmKobHILLheaIxGdNJrzGgK5lC" +
            "jsBlIkQ9aKqcxwARejeO0xljkKuWlmF4nGTU1J0R6KlEBJFCiuOZDCCGE5qMcCyNlMS9JvqcglgQYcw1oSKDmLkmr1TtzwfigUvt" +
            "TOGCWKGNYyGU4bWjqigjnMjK9cUAL7KF46gY6VLADI4mhCoxk0zBEbTVDkk40orwUADXAodQ8ImLkB61JWFkVFoTdYvRtQiJrrFB" +
            "auEnibWzmga9mSjJy5eP/OjH3+Rf+L2/137iX/y38u//g7+ff+2v/g355PNneXnp8tWzyrX1HDm8bWPGkFOmPpPtaT6dT9F43rZ8" +
            "NntxvHnzZsqi8j4A7/3u3/E7Pvrqiy9+5Gk8/ag2+10p+e2t9R952LePN5VvnD5faOqlqfTWRHuGNkt52Y2XW+PlRfjWN3f+zf/+" +
            "T/Pf+Kk/RZ6jip4uqIyqneVie8iq1Xjg4ojHwjWzcOhwMqJQOIkCBjLrczOZmRCOZq3EMQOZznynDpqxQqtMiCQiqjwxszapmOis" +
            "h1B0VsF6Qkqt+pmJZBWRM5KUILwmaAZvWSFZYUvMJM+6wT5PXBS0wIKqy1WYF3KD+Z2ImrQCnD6JqN+3VDyiyg4CGsnpBViNc4Bq" +
            "TZSxdi9xTDpP43k9aLUtXd3R0Cq3qDCGk8BcZZJ0YfiEZpznpEmikbgonkGm4RJkTDIbLhM/vEJArQWVhDNuhJagWUcCjjkLfdXA" +
            "ZxEiTgWZQWQUJUzqXtgKBz19FfVvIFMF8JlGZt4yRmbGvXwUUWFxrBzV2opRJatWGAI5SAOXXs9DBpJa6L35ek6qNo3VJpFz1WBF" +
            "6OvIKglxIplcuvDRRx/wL/2BP5Tf/Oa38v/+5//D/Nu/+I9nf/H++dkRT6fklyOPT2fkd+Vov3Gm/mOP+HW1/E0lvneN9lnvz08N" +
            "sAfoz7AP5gskX5ro+5ft5XvS5D3t+kpVXiT+0Gn7nNFCMFIkCTEZPO4PXMx59fKB/9H//N/lj/7Xfpxf/bt/k9vQTK9yA7ke/lVI" +
            "z8h18ZU8ZdbDrfmW/cGUdTMclWTe3i+LLuW5Ir6axItdBFFgkHvScDwKFvfwdWxB8BWS1SdjCroKt2SQt99DhVPhFXKJgMcK2YRQ" +
            "EKnalGXDfTLCadq5jjeF2uXJHIlW/YKYQW+NSePp+UBxZgS9L8RuVolESMY5alIBtm8cz7XTpu1oFvI7XWgdrteGZ9VNxykMMRoF" +
            "4KQm0wURYaqQZzCZxFQslXMa4o6F4hqIbLW7aDJ9q7wza+zCnfAbG8hwdSwbETtxTFKU6VXstb4R08l5QiuqojYjxOr+x6zdticp" +
            "WrmuV2E/aqMvut88V7kqOSPWDlr1y5hz0YuS0yHnKnuk1LMnwDCcCmMLJhuIVAE/Iut9ocTzibbanW06po1rJBLKdjHUoHkhyp9/" +
            "9pr/5K/9dfkX/uCP8z/5H/8P+T/+X/8v9rM/9w/6q4f3Lm+OmBL9FOLZJV+r+pehfBGeL5L2EPH85M7ZigBGBy5m7YGH7cWuvLRN" +
            "XoroyzHPxzPnZU/tzVrbezNRl24iu7TK1Sx59arx5/6n/w4/8RN/hF/4//5FPvmNf1Srf7ytSgq+FihjFDSBxZpkK6+o8pMUUEDW" +
            "KqY1sVR1sTAGklarVhSbQ0SqChm3YmOFSTikxpp0q0ZF/S4zq4RAkLPoZCLBXEVrSUjJmmQ1o6s+mFKIGlVn0qxd0ld9UFM4HUIP" +
            "ciRizvMx2KzAkes5UYVxdXw4agnZOOYJZ0UFM4SQJP2g2YboThznHbhxEeZ5hQgmSU5BbZJpnPOgq3GMiYhxmuAoxzHJmQt02rie" +
            "g6mTJhf8ada4OXjOitP8JBe6ixo5A/eJmpFhxSAaFZLSra6lCUEjPVCU65jI+Yw1YwbEc4FOzMp/QwoVR4SchqoxxzMRlbunrHtK" +
            "cg5AJnvrRCpzFmCUC9aQNMZ5IFpLvS4AK5za9azul2Sh3xNIT1oIqcbpa6drtThoKN2KKUQqmDOuyWZW6cd0DuBhe+CX/8tflpxv" +
            "+Lf/jX/Vvvj0/5a/+pufNbXLPsmHDHvh3V8q8dJGvHTNF3GMS9dt97BrA9r2att8xG62XYTnx2v6C8n5IkUeLHJXkR4pzeOwHk1b" +
            "VzGr2fveRXnR4M/+2T/Fn/ozf4Jf/it/mU/+wa9yfX4uKFkXnp26JlqBExG1Sxos+ChRr/JDsuBzqV0BS8QLWROr0VtVu0reRVZY" +
            "t+pWEmuwF1PFgsxWu5fdeJ1VH0N0FZ4Xg/6+4y5kLStsC5IMJ6XqTngsEknlEWk1+a/nG/b9UrD6kcwIzvPkjKR3wzKYsQgJJNdR" +
            "yKH4pFlNnPOs/ElNGbMWOfyoc4lZ4agZmcExZlG5MGLla744bCJSNLYB2jvTC/SIABkHYySXh53r85U5F6KLYKb4rPGZFMI6j8ml" +
            "7RwxUJ+kbcV/FWdOR8KYGYQf9fALuC86mIJOLyK9tBLBSAFBJp3AKtjzRHIyVx3DvZ4byUopRI0I4TgDVi1PBkxdkUqeqxRR5IxM" +
            "JUMRqVy7jmLI4qKKVilrJoQlHkJb4TVSpZMzKi3pWgybphBqDEkihB6T2RK1zj/8R/9QPv6lx/zv/Rt/1v43//7/ubme/RLbPjIv" +
            "k/EwR74g+6O0eNiMi0/brHtvQMuDlp4b+CXOeZkzLuLxYLpdpG2b5NGTaBIqqSGB0NN5aPWA/I4f/ZD/zr/2r/Lp3/8F/smv/AOO" +
            "L99wHGPtOkDGyoN0sUYWG2TRwiSpySlrAFtVpmbmfZfJXEm8BpJSN0r9PnHJYmCkxlo5CxC4VUFlRiF4VqFkSTuEiKpZ5o11vdaL" +
            "IBeTISuU0loYKhSW+6QmlQjFRy0405Xjq+cKWVdJQNXQplyPwYhJswsSzsygt851JOO4Yk04pB4aa6wd/sLzeVZdzYRmwjWTPFee" +
            "acb0gUdgokx31IqVkyaIJj6DfK7rNxF0CGPAIJmvB2d61SfDSKv7NGXWQuf1xKbC8zhwl1p8csIRawK1FTUIaC06KawFVRihBZJF" +
            "FfI8C2xzCiCacxaNzFZur60WYerh6FYajEDrO2cULQ0FlQJaVu5MJnnLBbNSD2lJw8jQhSsok4lOw5oyRNAs1HlmVA029c4ns1Uy" +
            "yZmkBVOKVN5IVHTl15MX7ZFf+Lt/T/71/+4fyj/zJ/6o/fm/9LPt5ePev5jn3qM9hHE5Mx6ac6HlxS5tG2o1CV+fZwP6GHNPsV2C" +
            "/fo8t57RVVtrEaaR0kRULGirLiRmNDn4k3/qT/DBxy/5ub/5V3jz/Cmvrwevnwt6Ek3EK2QQFYaUti5FSd7SxHIV3CGQs0i2Uxbd" +
            "aCXZSYIqElq1tqyitxZJpI7FDcwpdDCZqHYyBqkC80ZtngWcZKBRORI+K9wcK+8QIaXQOFOKKlDFKhYJqxA/S3QKpDK86l6ZyjxP" +
            "zJQQJQa4KDOOevAiIBojRgEXalzngajhKbSTpWxojAw22xkRPD9dYTjWOueYNbbaGTo5juJBtoRzgIbQWyfUmWMWc2bFD9ec7FvH" +
            "M5lHAWaz4OMiSEhR5CIGma1KEVEFe8fJVR5QT0zhtBvbSIhsiGTRy+4AlNXrcxCt2Cu0glbEjIgKhy1qV6sSbi4Jt9TuC4z0KiVE" +
            "TTrhljZAE0gaEUJhnK34veHkQj5HBK0tskRbrKqFNCNVznED9cIDWoOQDnOBdNR9S630aGYyourTzgWm83d+4e/of+u//afjP/0b" +
            "P6+vx2nNrJmyacy9p2wpss/pPfvZMlprgNIxBi1TmjI3STrpPa7eUt1ERdVk1T51lReCLsJjb/zxP/5H+eLX/xGff/YJQ5yvzitf" +
            "nVmrcDExySgIPySLdCm20KtK4kNrx7SQxYsMQopCfWNPVPnNyZjImkCypBKegWkSJogLRa2sCcQCL5AiWmdYJfty26XtbY4X9fAO" +
            "FSIdsqMBI6O4rLl22TvDYgk2pGhZERPxRPdG6uR0OK7PFS5KVu4UQUQw50F6Ytp4vg7a1jGHc4EKEc5c9bDQ4156OE9l2+oxyzDE" +
            "GnlC+EAQxDrSEj+KdVMbQDHPn3KA58qH1r1pRkQjZwDOKVlIryrKhjZlHKPUFVp5rGiVa1IW7SuEoEjupJBe9zzU7nS+rdVxV5IG" +
            "vlU0Y415r6kCmswEmwuJlCJUpFWZipBSwkhWymGJk/QbhTENI8ksBpEA+FLHWLGBTZKx1Ci1kOcqib3FMEquVTtqUuT9zASZxZzq" +
            "RpLMnLRsvH6+8v6rnX/0D3+Vf+XP/Df1j//EvyT/r//45217+aodM5oKfRKbz+iZ0seYLfNqDdA2aBPa1qQ9mzS1aN3UPMNM00xD" +
            "BENUJTPZQnhIQePg449/iG9++4f57G//LPn6Na+fgjfPQnCprT+TEKldKGKRqnU9fEtRsnYyVqiaWWJdlWDqqh9GTbSbmKhAnBuL" +
            "pPDxmRs5BFurVaijaaVbs0SHFYoqeuc9hhgWpYp1b5UP5vpdWrH7gyWPsUXsvol7E2wpDz3wc6CRjBTyeoVZ1hLWN2aUpm2eSo5Z" +
            "gMRSbwSBNGOeiTdhhpdiozVEVm1NhUnjOE+CWbtKGhKOj4M5ivepAmfCdS4OqRgxqtyTOgrOTwfdGOeV1pbiRJQxjwojNy1ygCTp" +
            "wTEn0wcstDQWB8wrbCCzCAshQlJC2xm1q4Y7rVU9dXiJvlIM0SB9aRtyMXGyFWk7fE0LKgcXWcGQYilLc1php4jW4mGBa5ZOVd6C" +
            "dUbiM4vRtMjkGsZkoJbFlEnHBSwN6x3JwYybfG7tjtQzbHRiZQJEkeFl06qFymA8D/pF+d4n/4Sf/GP/ov7lv/zzkpraRFs3bcfp" +
            "LeNsKVhmWmavSUhDmEgmZhkWEeZqqiZSsYBKgZqrgL3QwxGDjz78kMf3HvnNL79Ew2pnScO9crySYdZWJt6gOe5VGB2jFNOFeNZK" +
            "VOWK2oVcSuOXkoWkKcRKnDMLycoVIkhqEaXXpEmZhRyNpciYMCXQMDyjwJ4l90EH81iKs7AFElb9z9ekF5SQ4y5AJaoozKxV3aWI" +
            "21f3RRiunHak06ZWuDeXyNeqPkj2gv8zMTeOmGgWoty04x4MKQXF85hMWUhkPZ0Md2LUTpGZhCmOMd88EzJp1qs2iSPayuIiJoph" +
            "UjudoAwHs7NQ1khkCCJL/qNCQ0jb6/OzFskGtBCErTihkbVQLJVEke1rDDNhxMoq5C2JCJJwITkqdJyONINFFhCRO6nzFg3JguSK" +
            "8SOEBKJgUt4CNx3nbTtLkaoP3kisHgydhCQqVuwRnxWBGffSi4qirqTW89XtpgBZi7HWRmB76S8jsgTmksw8+eT7n8qHH30bbagz" +
            "VfVBdEzbInU01edMa9psjJBFW2tiTENTItrSH0wFFetCFpmP6YFKr0FpgrqwXy61XWdJaN68ueI+uJ5Rgyg3Nwop2tTIxZgZeBon" +
            "tUMICnEssm/F5zXwfpPulYVDLNpUyo3oVQVtl7skyTVpqeS8EZ/AhyBm+CormNcDMahV8sZZjBWO9JTCd6SQmtKIGnfQVAp9rDAb" +
            "umjV3iZVcF+0/N4vXI+DtjVyCtc5aM2WdEqKOCDJeb0uipgDG9JhjokPx6VYHkNgt8oRawH3civQZJ6gXvlw651MrVojUTQveTvO" +
            "Kix9440o4MxR9CyXYhEFiWfQkJogGaXwl0KaMxzPAtBkpSlVS12o9SJRcCtBLEg6xAofWLs7DVq2Us9b+dX4qPwTr/ovrWZvMY6K" +
            "U6y9eLRxBoFX7TGSkQXcLYlGTTSRpViJu1CgqZJM8lzq/iha3+mDTKVrMFXRLAS1at6yOLBRm03cpHdOmtbCqkX9niU/k4cNnrTL" +
            "vA6ZLSRIjSzS1VGlX7l5b90tClERqZslxR4K8YSuioQtmD5BNrJVgVjmIOeoonLeQg5f9aLKu6bdOA2VLyBZBe4VmqYtSRFSYaSv" +
            "PMaEOB1ROLviJOIFkJRrhaykugyFVIrBf4jcwzGiIp1SANSkfKaQwtQkDyr0SEGnk8xFthA0lNBBStT1S9GokBWqzrXjS5B+oipF" +
            "FL5ORIskHTk5z+JdSlPSWSRtsCa0NJ5ikk05zgS5LlOmqo9tuiGyk/LEMSc5vBQE4TTdcA+0VS6scQNhKnE958CaQQg+Jm3fUTWu" +
            "xxNNjacVqkKjX0obGOKolG1IzsRlMBeLp3byJNLqXh/zrowXKtRfKr3FQFmkesBXMpGLC+sMZBSPk8X1nMPvRHdECZu1I1mBclX3" +
            "zUXNDdJiIcNS3j23PUTBoxVdkcXNzRvZvjaGKl9kScmspHXokpWu6KKo6oUJSAjaiumTC0XtWUV7SGyvxdp6w+fJijPFfSDdFK+q" +
            "SGsqp6fYKOONxrbJjJNVwxRtSHrIlFYOAVFKBElBrSM5C4mykhZZVnh5XI9arRSOYzCXjkuiit02S28yF3OGLEz09j+R4jdGUHzT" +
            "Ve+bsfTtkTBWPmi3BH/J7w18CpKVB2boSuBvMHmgXhYQqksQmxUm59ppMxetjXooNEs/4xmlYAhbjgi1M2bCyFYOKksm46709Qz4" +
            "kuDHGMTKRVz0Dn37KrX4SZkgtbqB20PnzfUJXDApq4uTQVa8zDlXvjSr1hqL3kd7qxXMs3YZX/xJXzhYijB8VCRhRuudeB61+2Uw" +
            "n51Z6AXWSg51EqVg0axyzqpxxpwVY7S2ZPPL/aCBD8jWkVlyMaKAN4+1m86gWe3mrsVWESnEOCKWPUeVHlRL1K8iJWnsNU7HOQsk" +
            "UaOpMXMi2cssLCvyElg0RZBWPjkqlCZ1VqojGjXRlqQLllYzK/UKr9phSNUqcySzdboJ7cZ+knouhLaI4xAxCocQMKlagGaKm0g6" +
            "YuZS9dBO2/YdHcHQxKyhoZhs2ApShSzrCGuVyGrDJNEW2FqVJMr5ajxdK4ezjsw6ubQiCE29MUvsjoJ5WoWyUsTrxOv7slZT9zVq" +
            "KlWqWEwXmYV+Zi4Eb4EQUwSZDcSRqBqWOniWyw1adpN6gzUlybPI3bmIciqrHpSxkNwgT1m6RKndaekSoQjQGbpunDNCkCGc44q3" +
            "Rm9VFhAVfDrzPLC+LRWFI140tyDWxudctMLJUsxbFazFOca5/F+qTGCLX2mbVUQhisyTyGLcpDsqHbWldA9oKpzXgVlnnI5aZ6fG" +
            "02OUrCptEaWdkFkPdShuis2KPERXCJeFsEYsAXTKnaAfmcxTloaz9sFcYx+RaNvKEU3KF4dIzGThCYWipxvSis5mdiOWg5rgI8vy" +
            "xEuBr2WvVjpAmUW4P5ZNSSsrhEjHjyXUXUIB92WJYstCsQcWVmycTOZa0Esyp4iXKWzrraIdBWutXAbiZA5nRtJoSC/drDpoF7Zo" +
            "DAZRLqdvPVrpDT+uhXZpIFYMAM3ENkWzsVkjrZBHwZFlOyhqpBrTlN42Ip4ZczC9FQoZkDaXld8qtnrdqKTAFnWImCWyDeWMgpAn" +
            "peQWqbwkrepTEnpXkmZU3iALMJlilRNkKepTKgSJXELXLP+XzNL16ZLKpBTRedqS/CzLAzxXHrTOOd8SfVcAtFjDRbhuWoVo1cqd" +
            "xxjUlQrjcMSMOaNkWLJx+omrINkRDXwEc1ZpQjHCSqVR23VjTr+jg7RSisdcCW4O0lc+TXErrUXB8tbw54FtG4pwnOseylweMI0Z" +
            "gs8EGXfrh4U1F/jl4E1hnohUkc3U8bDSb2ZxNlW0zs9WCcErzJOs+yuaYK3KGRp07YyzarSSrJCeUtOnlF3jss2YY1ZpyrSI2jce" +
            "b74VC+sCESrtWVjBojeW51eBRTeAO6PUOh6Bma576YgKtq6hOB8VxaTpKiGVUZ6hyBSk+9r5DGuGdUPbCtY20LHGcpXaynew/AfL" +
            "NdnAmi92RBR7RZPmDdFlNutONmGsorlRyJm4s6niMZmzwjrPRJbro4QtcvXNvKmI2LYG/WZDmMuWAnIZJcVbM6gEmSXpYZGGc/qS" +
            "VS8aEq2kTTfmy/IvjiwkLImyTyhoq0LPmxq7TDAq74kKJ2+K8VgqfV+JuC2gKFaxUSWX/UFZSpx+rJtcq6xI7eblilis59OdmIbH" +
            "LLBBSvalbbmdHQfTK+Qzn+Wj2W/mRFJi23QkwbS8Pcdx0m1DdZ27Ku7FvXzx2DlPZc61kGUVm2M6R1Q+Jl7ysrIVW7XUqHA/QsiR" +
            "tI3K4fImkJWa6AvjO86DbsXciUjU2j3tmLJyHoycc7ndFblcJOt+Sgl+m9d4pSRqhXxHzCrIixb1TxKXMvgyW3I1SgDQbCNEiCzE" +
            "uaKmwnjc+vI2ikV3LInczTq6STGHznkiy1WB2y6eHe1Fr8vlDFOEjKxaZzO0l7WkLJwh5mJPpaO+XPAsaNSYtxNovXzoFUP0UuwF" +
            "LZjZoxKKsEnPovC0ZSInKOEFD7ebJ4xMmlpRlTKW1VaWMkLL7TrwCjvybZ2wiEGLaC2Bi2C5LAZUkbN2xLTbCldeJ5JVQwopxo0t" +
            "lXYuGwtJX0TemthZQDuGVSF2bemlfXM8tHwsvVzpRigisyo1Szxz3nxzZgEviSI2qnY5lJa16DhlWTFm5bf7tnEeo+qWKUgvMnvT" +
            "EtiOKZh1Zg68KaplyZ6pJRjWer/PyoVK8VGD2E2RrRPunDMXBWuQGO+9eCSsIe3CeVzL8fpFw4/lwTKSKCRspQ8lmfJVCiKj2Ecm" +
            "HKMQynSnd0F2K+QxRqUai95l1sEHkVljrRW+2wqzZXlYeFR6YCvtuKnrRapSKChTVg6vQeqsGmT4XX+aLQgV0g8kG6LKTEG1iBDl" +
            "6D/IlmjrtZLOojCK3nb8WM9dMs+qL5tsKy0qO0SXQNogAzapMskZ0FHarliv85lxZY4ql5R8rzam8CxyvCdnLw7JnNC2GzvAjYia" +
            "DrpWRLws+ZBJuGDNyrI9C2jA13E0mDG59Ia1jrVJHFU/Uy/bgptcSaImY57LZEhLQ2YqNQFyrsLq5CwSJzJycQRlFdKXlKTX7mwm" +
            "JEaMWdo7qxAzJFAtO4VYNcuM9VAt1gsRaEbZ7JUTLMJcxflaSfOmBJG1Yo9aGaeWzi8pJLPc5w/OzSq/iQo/tr1zTud6jGV/PYkU" +
            "/HrUDqGtBMtZC9TzOctrRWrnbyaEBucoCz7zsn2cUvStMQa6G7Z1zqeT7WEr+//ngefguJ5cFliBKs0Un/VwmGQBDAuNPBlFsl4k" +
            "2rJWrAUZdZrujOHQg2Ryvp5YK7qYH1dMOzNrp9j6jqhxzhOf9V1YIAs4UpWle6xySCwKWteOI/eFWKMQ9ZtN4c2gJhdYErPYPBlV" +
            "N1SrPGx5D1dEZVWsT0vamAypjSGpdKuAeS9vGVEko77z5swZucyr8x4dmSabWoXMpyOt0Rp0U7Qppsq2dx5jR3VDNHn2yaWcofC9" +
            "Fq2vd0C5ecSalrGOFe+OFbJNERqlMhYtBbtZBdZpyvNxrdpUsBTUlTWFLAFmyorBc6VRchM4Ee5FKVNheBn5qMW93hZLZnQTvafk" +
            "Kn/IYnFUMp+Az7JS0Kx6naxV8W0IKve+BKFLRREF/kSrQnoVlWXVPwtdJGdR3KyuQfMGEFWYpS2RVkV2X4JfP1ewO8tDxpug0kkf" +
            "bPsD53EQc3BOp+8bPQWTBGkrkyzRbY5aHva9k+4FREzneh70VqWT8xyoBU2U63kiJuy5cfjJ8XSw607LYudoltWhROnlZpYvzK6N" +
            "scgAqRO1hklJk0z3qqG1YpOUK4VVVOKzwlspO5Hhk+kTvFDMvtUEiliAyELAdak6cqk+cinGEsdaWTAWCWPenRJs8XSLcx90KXWF" +
            "mJQx1VNJqiTLXydXyIiXG7kseprQ77rRWD4hMyat72hrTL+Wj9FMQhptMYS69ZpoOsmYxfsU8BF4FzQbLeVtihHCXEbLmsIhb3ux" +
            "gK9w9OZ72MpdK3JJQ0aFgn3xLMPL6i6WdMTfMdQvKk/HZFRtTBbMK7WDJZBWCulIRTVK0R53z/tldpR3zV6s1VpEVu63+IjLDqFq" +
            "8xWruzrmuvigS+eni4AdpRZnMWFuhkU3O7ukKFG3kLbYMbk6SxSj3m/9Lm4Y7XLxThoiSy2fS03gpS4/z1ESpyj7QkPwcTJTV+OY" +
            "iZpC29B8XlQ8I3xgVgudSFnsx5J4uVOqgZtJE0rvnb7v+JunCsV8kD7AhBmNlo3QwGTCw855PcuDtdU1sxT6LQXtivksBowoc+k+" +
            "Myq8RZYd5emINYxYiGeWAVcuAgMr7KRQ98y8G0BhbaUa1WFFlvt6yZFWOWW1RlCZKycvBk/OuFviS5RSxjYrZ4aMtWgsMC0CuqBL" +
            "4lUVFSWm0ERJmTXBltGTSukL5zxovdy37cZ3Ni9GjDZujq8+lqWJlQaxCEpBdEVbqVaKB3twHI3r1RmePK9IjE655W1F1H+nU1Qp" +
            "jC3WaiE1KrW9ll+jZNxDFWWtLCr0veGZxFHSGF/8PTWpGpGUtR4Lteq58kCpnSdWjwNnViFd3jGLzWVWpEtwO3Oxt6q0Yf6WWH03" +
            "Vlz1MVeIMDQr5rfMUiiI1EOmeSdvS2RZLCzSs64uPnHTC3tZQogt3mc4acuzMqs3hjYpe/lWD9au5Q43ZmFhPidHRMlrVs1UpCNS" +
            "HZRESkjbeFt/K8Kzc51FoZJlX79pOQPMOQqQacKcyWaXIhj0IgYowoxZiOTirSrl4YImzToZkyFVh5xZkQmriUyvmVHyqIjy2CHx" +
            "4cu1to5rljQTum1wPJeXjZfCRXWRI2biImzay3tmORsYWih5lnpCNGEkwsTMGDlXv4w6fsbCFtZusElnZpVDRFrNbl9US6+QNDyK" +
            "WyDBdK8ISBeLyxO2VhrRdIxexP3bRJ4TtYoIN+xex70V2S2MrrBblaNuJlWZDZVgL4cTmsPQFYv1Gzq62oOF6mKV37qm1KSQyMVM" +
            "sbVy6kIIly4vq/50fb6y7xceXwTx5AWoLMu5lqXnchE2czyrmK9LzuSLIF9EgLISKHu7XMwXXR4ivnaqYqUatZIRVUBvmcTyX1+L" +
            "31riCh3TrAFGb/KTmy9mLckpASMWFWvpDaVC1RK6Vog4lwhLJMgpuM6q50XWart2SyI4ct4dBlJi6fwgZjLFy1Roa1zHQLKx9U4m" +
            "XIfTpaAkTTAtl7dcMH7fOmc8MX0go7SJuo5/c/yeJSGoso0YEkJTGMYC3YLOXgPlvtgpZSexWcNDmZorvbjtOEJXxeOskFGEOSab" +
            "7ZXj+kmPqF0ig/SCtWzZa5iVOXBEkNNrd1xboIpyaZ3noxzhWl/pggnqtZDd7QlvxmGZZUFkxXTR5WNUz/DN2Gk1tZFlHL1U9NJt" +
            "uaAnY92zfYPhtih/BcgpSspYFp0bZoES7NLYlBJUW9UtmVVvlvaOYdZcT7oo1Qqo18TbbpHorHOF1WrsZkBcdvwlpKUKobQiJ99E" +
            "sGZKrBV4t0bmYAYcMwr+WZ18LBPPCkumCEIZIQmC5skSi5Tw81ZIz6qxzTXRM71yiXt+V2jmrb9EGTqt8EbK0kGWS63f7PWjQIFc" +
            "4bVUJ5riObKY+e3uUkyaQTbSZpGel62hhq1zr3DE5FLGTFPw3FDmctRW5jnxGTxceqnQrfIEXz40hHOK4wjNS0fZVdi70NqF87yW" +
            "gfh6cD0WMHQt9NOsMX0UhN86/bJzPD8XWVuVF/vGeRYtrgy0atLfmUPpkIrphm61e4sXH1MyV4FeCEaVRBCOedBs1QNbFjqYwuG1" +
            "GJX6pWxB1ArNrhLPKjMttLtd+pJZLQDMrEoLunbGrMX+GFV+adQiISLLCmMtMiQ+C/pPUdR86UfnCil1OT1U+aaIGLaAwVrMV58m" +
            "rmfQRcvjJ4tAALWT6/J4zTTQxozBeSjbXm59Z1Q7hq0ZMsvcTGP1SzDLyFydhB2awagSRTZITickyn1WINBU90zL5dUPqQUIePi9" +
            "jqdqS1tWnpCiowyRoGzX18RIUVQKKUWqM534Kpi2d9QS1MpaIQWE6/2zcZssztphbRWac4W07SavKMJxSgEcWj6Zty5MLMftVCdG" +
            "hUiFmN9s4W1Jq4ruJiuXpZU3hq1rLylUgQsVQLUS6Oa4G0uFCK1pjVNvzDFQOslZIe9aRTVgE5C9KNPnGIt/2ctx26qdkbUiuM8x" +
            "iZxs+4Vte+DQJ9ThOo5KCXJW3fIMTqu8LEiGFMCV9/Zus3ZlqvJcTaFsqaRvTXaEGEJoQ1tB7LUrG+pezncII05wpXfDA0Iqk5Yc" +
            "WFNCFz3MK9OsJjvFMjJdPqHhjHFWpOXF2hFR9v2xdJhaTCG1YnExz1ovb52fpMJlskJPFWFib9sYLJpcAURF5w90ebrWoqlakrB5" +
            "z/2r4ZzEW9pkOcQFuhV4VGFcsDdj66tGaLb4wZZ2ksvBL8wkpstNibBiwkm6WVEc0KxqDuE3OXt6mpVXcEH7QjTFb96RPkAbTUrN" +
            "4I1F4C5irFKoqMhi1t+6VekNrNHVg0KKPFxL3T2xtVgTQooeZVYq8Oal5va2ws0badhjiT5vHQeLEpW6dGXLN6Rqkkv8KY5Ghasj" +
            "fQlAY3FQk56VR/lSbUfGcujWVfAtXiat4Ju0ZJ6jdIOZ7FtjzLMoaxG4KL31MgK2hqVxPZ8Xbxa6GYMkjgPV2jFuULiK8LBvxVTJ" +
            "chffbWP4pG2d6QOLpS2MWiiroFtpQyykVkzv3aNyOmHJmLN2CKp2p2vhiRsXd0UOGpAjwGR5uZQdf5oR4nctX0jg9fCUTjBLzVKs" +
            "llJhdMkyCGb1lbghnT1gtnvrvDgnKkV3m+dEoqIWLzu/hWjn6k27OoB50Bd/NQXMlbawgBuId+9HKKv1m9X9beii8yUqk7Y6qvbL" +
            "XsQVKWZZY2LWabbE6BFFgE9F0nJ4cFQIWWDEaLeGIdUabRdJ7WR6CwsyM0MlwtKiq2YwlyywJCg3i4MCoLTCPK0wcoZXUSJh71td" +
            "mSVut/yoVsI0yH4DG2676GJyaLsr4svivQbYFzZpeitV5FKEC02KhOuSRF8h4g0FXUx+68sPNPLOeKlGPbkao9iipxUBF61duXRr" +
            "iVvlJokv8nldfzEpFulYheOaiFWRXqXYRu5niUSDajKTSdd+3wWZMM3LxczKZl7UaOHoXmWeTWvnmIegPetBuA78DOYxCpmUCdJQ" +
            "jP1xI8IQPZbL3PIXJZZlv5XQOEs42/rSgHrDejXAmdPJsQyVctXplpN3yFz3qRgtEivPlVvLuLw7HpR6wVCdRfJPJX35yizFRLOi" +
            "Fpb5c+PuZdcaj9tSV6QWbXI17Ln5EkFfIuPAVrF+3cIydxJhUFzS26K3t363z8yl0ax+JRX56KjcVaTC1doxi4M1zoPNqg3DGEdx" +
            "SLMApN4b+15otUmmeCS5B0b6PDwxR93Fs3xipmU7ROIRHJ+e0uYaN8+MCNHlx+cRUTJo8dUmZVZHo01LijS9es+1Nul68qzVA9Dv" +
            "YWEVG0N0WR8G4nk3wq1NX5DloIwImtVfQVTRKIZC3AvuiTJWTpP46uxZJY+3bmuZcdvM76HoXFYaBLjkCm91+TYtTunqCZ83crcX" +
            "oqeRy3ZjuTZXN3OmrKqeVA6SkwrXGlyjLRPbsms3XQwNXzuplpDUeq8H2IzhtaBtl0eO6RzzwGZj26sO+ebpuVQBzRBNWrPKS8fA" +
            "bZVtxsEmnZEVrXQrJs+pgUnlPbI6B491LWW10or+pYt4GEuEa5UWTJ9six43ctBuAtxYGlkrvWESNE3cnUEBUCpaYZzcOnG9Q/tb" +
            "lMURZ4WmWT0N51GTbduUeRS/VpsiG3cesrY1ETOrM3RAnEGuWmMBuLbyRJDLej5iETRacZDNZHkXOe5Cl8bD3go4nCB9cZENfAaP" +
            "27a8jeqZaNrY98bWqn9fKCnmYa5ONtdMl1CnEXOaT13NghkyvfmU9CkpIyVHKHPE8K2JI4SYpK5WqkYV0zFwWYl0OEExDrbeaGfU" +
            "rjTXA776CcpiZ1g0QqFl0aAiktZk+ZDKEvXWzSGyKEerTOEJwlYizenVFluW/my5JHuWIZS0yZyKbHJvFxSrlY+z4PZeAABWIVVN" +
            "poasBppUSx36IpYMqUlUj2oVfBWqUcvKS7wpkScivbpOzUS3rUAs9bUzBRvJw+XCccwyEpIqEe2t8eq996vB5xdfrV0yiDEAYVOj" +
            "d6NZq5V68Wir0F6MhrZVztxOaJetCBEZ7FaudxUWlyt4I4tIThlTyRLAivW7aLsinqBtbXnKrEJ/nHSrvP7W6k5UmatGK3h1OloM" +
            "FCkCLzPmaiWwWnUvBJYs/V9rN3+fXMX9gv1bb7UznRWOWrf7YmuLsJ+zXMW3rePjXONEGTGL83SeFT6vFeY2iYiscky/EEv25eeC" +
            "7S3pfSNxWgq9bQshFfbeeNwahvP8ejLHmTMzU8Q91TNsWuY8NEfInOE6NWQyM9rlOHyYubU2M3O4j0ODUxpnjJgRbbaWqZOkW7kf" +
            "rAabMyBj0k3YLi+wra9egOWO1kLvE6OlLyv4qhOKzbv9e1gs0nESFqVqR+6OZqK1at7idtPydImonnR6L0lUm+RcBVVJmNHYmi0d" +
            "wAUxRyxWfiuEVZgoaveOQw1boElDpBpHbkvl7yn0Ww6rS8a0ZP/hwWzVIXg1ZudiykTRJgyvh6Sv4r9AKe5xmi5CdAabFKsn3Mk5" +
            "efH4gozJdQy27VJ2h201W3UnfdK0QQrtYV/hbO0QpdE8oW2lnZy60OMqnJsnuWqFhuDnpGn1eYjFgE1JUhqG4TkXIlz9Gs5ZCpm7" +
            "FeR6HjIrlzIrecMg2aRx+KRvheZ2W+wluxEQ6l53bfiUe2f0pvW+JJdDuayifNSYUm5xN78aDUd7WwX+Zf6VyXSna0ejdmUzIxmV" +
            "no0K99tqL4A6uqw8giKiW5MSsFsU26ZXvbq3ttDZQd+UVy/2fHj5MmeOyMjoqlOVkS3PFpwucoTHGeJTxWe7qs6XIvM65yEiVxE5" +
            "0uVKcqhyRBbjZoi7TeyQzCbI4+XCy+0lLx5eEAH9stG2jugzXaBJFvq4wEqtijlTBHa5e8LIap028eIV3tybb44IGkvCV+HsTWLD" +
            "6i94641VzJRYpP9lsbd6z4ZEaR4zqqnIasyZsRL6LCZG7b7lacnKcz3Hrc3eTS9eEzBrIbixXHJ1P1oJKF1iwfFLga9FR+vNOMdR" +
            "XJvNmNcqfYTWjWwk7WHjePPM55/+gMv2gshBV2Xbqtp7C3PFOtOdGYptxbhwn9UoZSTjGCV0vYeAxrAD6xfGedDaXsr0OWntwjFn" +
            "5bYSMCgXt+mY1W7kfi2uZkqp4Bdd72KtUOJutGUlnx5sizllm2FjMuKobsMxedga50iaVLgbqQWylHcluq8cVStvq7Z4W01uH6Uv" +
            "lVqIMpYsS0t8rLZanWFMv7LZI+G1G9ayokV4EC/CxPZA2LUm+opqKo5UNrt1Fi7XAlHBcid1tb6Len76JuwqqJASma1rMZwzZ1qO" +
            "lDwIv0bqNYVDhROVcUVGQ3Wq6phznhhXVJ/TxrOGPWXqNaYfXdspkv2MaZfLJt/61g/Lj/7Ie1yfP+HKrP5uQMN42I3PjlqZXeXe" +
            "Bx1ZimWB7qvzTSvCMl4eLSG6GlZWqGSLS2irD8NqHl5ViLZ6WVQFtpBNgrkb6UVhUS0irgZEqxZf5Uta9RExXRYWN4uKZWrUdPX6" +
            "K1XGzQ+1LXPmvFlrSCnD1ctqPaVsQJSk7Vu5psUkb/XA5Xu6Xy4VAkUnHmLV6RYdLKod9X4xLi/e5xwnG71ErYtCFR6obTRd6JwI" +
            "1npxEWN5+2xWHM4xMSnpTujaXccsW4ycJd4uniBbY5lP3Wh2Ub45wKbCRGnL1bxpK+bUVgjtvemO1o61NTDbuc7azaUpLcvHprp0" +
            "KXNeSw7oS8w7q0ekWDCYPLS9pHM+ikCRt/pcXz0sAmtCSiO0umuFBl0fmfNkjKBp53FrPI9ygNikwaUtQ6eAdoEo5PP0G5mxIZ7l" +
            "HqFWcrt8R96nZaJlCFt3RCfNL+XF3JVUYrM2U31Iz1OOvKbznNGeJ/6cM551264EZ8nQzeZ5HCcih59+Pc/zKU1eH5lvwN9sqq8S" +
            "f9jaw/7eyxft1Qfv6Xa58DxCnq9XeXrzTLfOvu+0Jm9vxmKDsty2JKtQ2ryMhCoez4XOVcIvN0PgtfK01XEnRe+ti/MdEyazCkGD" +
            "qLbQqWsyB61VE82pxVpYWurCt0xXd99iV9AX4VsSj156NKkcSVn2DBROXuDBO69pLkHrDVAqVNWs8hZDkLYvcbBhl0aKEecz4zy5" +
            "vHhYloqgsi3X8gKR1IzL9rDkOL7KKonrJHLgcXNNE8Z4JrP6IkQmo2wJaHtf4l0l5+Tx8sjT00HvVk7fYpxyYrYxxsFsuWwgKrfr" +
            "Wi0GcoWJTYVx9TWpyp7DNTHPlZtViCxbw2j0W7grZdEUXuyQI6RUHa2XRf2q80VWOwBokJOca3J1Qd3WQp1Ia5VKeCJWhPeqpxZD" +
            "BVmTqClHDESStpoI5SqXKYa1ElGnNPaFhiuCtNW+PRaN0gy1C8KJUmwipECiKgYmppKPTbObRO82v3oa4/qcVzV7Dsk3Ivnaprxx" +
            "lecIvZpxvHrxeLYPzfzTVzr4Iq4fffTNN6+fP3kd1/jqgw9/+MsPP3zv/eu4vv7ys6/2h8dX/eNvfWRTpnz5+k1/+uw1LZ/kel6R" +
            "ceCbYxZMUx4vL6Avy8AlPZGlhiiTHN6pC8YqFq/6HaWMl5udoS+zJ6/e52lF9xItO7ryRy8Lw1t4kFYCWxHWZL91gF1c03uXqFIW" +
            "lVP3yitt1RZX3hdRDI2gbCUqkbfqRJvF58ko97mSXFVIyzzorbrttr4zRlT4Y4BWCNlaEuMNtm9oJuqzQI9VtJ5naTNjXov8XPRH" +
            "+tbLE+YmRYokut5R65ilfBEtClhYvb6/3Ct32WQpAEpFrlnkfR3J41ZuBV2kUNo5yRlc9geux0HEpDdIr45GfduYPtFNyDu3syTS" +
            "QtBkFqjSknEmXW+t0VmcVGh9q52mlxNaxkCtnhG9EfEpY6t+CXysVnZRzWu0NSTH6g1Si72F0F80Tp9oGNHLzc09Fg1y2VXEwgBW" +
            "T8RWLIEFUPmyn1BMAvdjOc4p55xsrbFtxmVXmnnuXfJh7966z5fvvzr/0d//7Prk+kba41fom68m+WUgry3amxz+bN1PPV/O9mnv" +
            "znc/HT/0Yz90/NE/9Yef+BtvXn/+2ZdffvjRB19cw1/NZ3/46KOP9sfHy/bV8do+/+wzsfEs7/dmLy7Gp9/7XD77/HPpl41+6bx/" +
            "2bk+P2Mx4VbADYieqLM4jNWPoEyxVlLtFHKaJWbNGERWS+tVKlwhbdW5KpyLAm9MFnBTk1ETbOkWdVkiiuRy+haCibiuELX4nIWI" +
            "VzvsmblaZVWv+7magDbqvGV5qmbUCowm0wyzWPrBC3EejNNpC8ovOZeUzk47tm0lbWnB3vdyyrbKoUpNUJIgMaNLkefnHLx8+QgB" +
            "z6ezr/BIYvmOymTfLmWpoYUW+1l0q3nZUS27jYderJyrOOQiyzPpl1ZWfyvpbmbgwbSoHosrojAJ1AzH8Oml32utXK5NGJFLPibs" +
            "fX/HzKvI52FgMlf7ar8zWxSpHM9qAfWZS3dYE++mrlErh/DiZ5b1yoiiSJoqlqvHvcAuRjY4PWm28tx0LAyfgzGLBN5bK09Vj1Ur" +
            "LPBRtUjYLHsNTW4WUqg4bW80zdxNopsGlvPV+x8c773/8fWXfuk/f+3IV+n5BdM/R/gyNL90aa8zz+evRjv609NsvPru/Mk/8pPj" +
            "3/rX/93j9fzs+a//p3/1qxHnF7/5yfde7Nv24sNXrx6ux9g/+e532+dffK79octLVa7j2i+b2a995zf1N77/A/m93/ghafor8kKO" +
            "fH+n+tXTSsJguQS0i56meffr9DAy59L5FQkAC3whqwWArDBSvSSQTk2MlbDH8ozJVTgn36G53eROsqzaJRdPTpfMSe4k85rUrbwm" +
            "pbisq3X66nyktKxWa7SlDoiSVY2ocEu3zvX5oAlsD5ei4bUSqnKzx/dBT9j2thDGAS3oUo1Qcjm2CbYoeJM8klfvvVeNWFTYWz0o" +
            "bd84ns7VAKchOelmtNYZc+A9aHHjYQaP+05EcL0OHntJrzycKWXVR0QxUQSaGbIlLWsHuWw7iuLjJDG6VGhfpkwDrJVotpUJUy55" +
            "WCxPnf5g1QMkElmSAh/w0IxsS0GiFfJbZOX9UpYS6EkzY2ZR3C62M3MxmJZzg4rS9wt+enGaRzkPtJXazBnMnIWetgYXo89Ftsig" +
            "mZXx77JgFFu+rKvvxG1CWpNUgYuQL0LzIvDYmz++epj9EscHH/3wc6S8/s9/7r/4UkQ+v47rZ26Xz/x8/lxmfoXG0zQ5FB2Xyxej" +
            "/fQf+en8qX/7p+Zf+as/e/zC3/4vnj75J997fc75+f74+LBv++WTr77YfvDd7zc/pr3/8kFevnrMh9R4tLxcHmjX+Un7O3/zb+kf" +
            "/Nf+rF6+8Q0uXz3J45V0UclQaDVxhGKZz7ZI02ujD50QZTkg6neNnJOL+VLGTMWjvDvvLmPgmw/lrd7TqktOxs2h/t7gU1hk41te" +
            "uIrLLov0vVyCxLOaoUQJlSVWq7Vckxa5h7Kzttq7ywCSHNeTV3vncrkgkhzPT2XulGWg1Q20PzDGlb6trrtWpYp5JtbeNhoxTeY8" +
            "MVFePpSRkrTKrx4vG2+OAzsme0u27cJ5jqJbiXHGgWnjRRdy3jx2VruzCe2yuuGmo97YpcgFnobtUUwcnzzsSx40q3GLpOO2ryac" +
            "yrYL1+uoOqo0htcC1TYpF/JZY6S2iBvaOUdFBa0bwwYmjb51RjOmF/tozDLNXKReetvwMWjWqzlOBjKzFCc4hNU1TodlaaIrGhAV" +
            "fDRMYWu3c1K6lllUV+Pp+oz06idSrpxVillWQbQqg6Xs0KXzYGQLz5Yee7/4bjq7xtlfPjz/vt//B9/8/N/6u59/5ztffip2+T6t" +
            "fX88+w+gf+ZNvshxvBnRrpen7bx8hLef+d7PxM/8L37G+WXGt/7gt65c4vWXn7zZthj7J9//QVeiX7q0ve8qTePh8hAv1GaPOcVy" +
            "v57W/9Jf+c/aT/2Zf1k/+PjbGl++kSOEvB5yY6jrrQmkBNNl2c7IIl63mkTL+PdWHSpF/Apkol73hYBGgGvpGnPlmgXoLBrZUt5X" +
            "L/tFO1rQ7M2QNtbki8Wei1whlME8ZbUIW12FpS1tYVkcSmp1XcpYZOiN6JXzPepG74XWnccBlrx8b+f5+UACXr56wKfzRo3WhJfb" +
            "hZiwdeXYT+byXHGHpoZbEcovW+eIWaz8viRJ2VbB+4Jp0nfBD8NamSLHot5te+N6LDlVt2pWympNhpdQe3rZjEQxgHTTUhaksAmM" +
            "Xr0kI51NDdt3znHFTGhmJI9kJA/aOGZJfrQrGkepTjbheD556DvNGjkc3YRLbIQPwp3NbuHfLG7rcrvOLBv7trWlzi+WTm99aU6p" +
            "lnCtGC16VHNV3dvSupaB1wSwup6Yo+R0OUE2LttG5iS0kVKAWu83onwRDcQjt95pEvTIuGwSuzV/+WDzvReP575z/ZHf+WOvX334" +
            "8Zd//i/87z/1Zt9H+ic+5/ejy6e75uc92+vP0TfN2/Epn85Pfw1v/CdL6fZt5oM9HF+dXz1tfWtb3/o33n9oY7gdr0/J4fH8+sk/" +
            "Jeebvp0vTE6N8+Gy2f4b3/+s/cX/6K+2f+ff/Gl7/dnn0h3d9DUpKRZVq8u1u7RF4hav4m4x2IsfeQvDqn/CKuRGsRnuEzVz+VJU" +
            "k0ZZivMbGVtWiHlzJWN1Y0VXIzaR1Vs9i9dZ3slLolIcUX2Iu9VHLqcxvfVTzGqEEitkvU181nePcdzM3njZL/T2DfpmjMdHrs/P" +
            "bC3I1mg427YXmIAyx7X4jIvb2axxPF+xfkHVcB+8aPa2pwPw/qsXPF+fMX3bkTb3DXbj/Qien05MO2aCefmwRC41eF9JUyjHdHRr" +
            "dN04zsHMpfjWZdEXxnv7Tkzn6lV2giKGxyjx8eXxgXNOjutgXzpAVIjeQCaiwrY3VGE3OGPiftJav/vQCMmlddIahwTNEuOCSjVT" +
            "zbuMrVgx3RrXeUVTEevFjY2gWRkumcI4J6HJ434htHo5nj657Bt9M47XExhFdpBWaOu2yACZbFKGwoZmWsMy8qKk7cRj1/lq03np" +
            "eW6bHd/8kY/e/LGf/JNf/Ud/4a9//kv/5a//ALl8byjfS7NPHrJ/2h/aF9fhr3e9XN39/PEfZ/7iL1brjKpD/zp+/fA6RrTri8tF" +
            "f+hHPzAJk6fnk/Zy5vNXz4HnfHjRDwm9zoznMcaLZnqZ0fb/8C/8x+3Hf/8faj/xX/+T+vz/+88E6XprS+0hIlQPOPHVqVdKkuIr" +
            "pKzeBTVBS1J4a0VddKVYuSVRLdfwZWm40NeslLHaW2cVa2+8U6JoYoUmzjv5V6Lhcmu8Hnd4mpmrL0SBr9qKtFx1vip5hPRC7+TW" +
            "UagmxoM1fAT2sPHq8pI3z1/RLOgPDzw1qhPSw87LrSRgIydNhIdvfMSb12+KahbC83jm5QevCvRI43k8VzilF+Zyj9tUefHYqDKR" +
            "cZwsCl91mXp89cjznGym9LYXUKRVJtj2jfa4c33zxKMH17O6ID9erMyPt0WkV+F6TojB46XzggtjHsSEh+VF5GOQ48qlG/tLo9kL" +
            "xriWhYdDeJVDMMNjkCn0F2UCVa0TlrLfb+CL0XWnmzDGZEzncdvKtWwxeGYmEgeXJT/NHS7ey091q0LyvJ5cHjpb6+CzNJANLBVR" +
            "5cEEe2xL1d2XlchYdp5Vs9UW7PtDJklv5IYkTrx8ML9cdD52PR9f7scPfev95z/+U//yV//wN3/zi//gP/jzn6m+94NN7ZNjzk+m" +
            "xifp8em86ldn++Lp8dhPf++9+Yu/+FZTLjeLmd/3+35f++KLL/qzPT+0y8vHl5qvnPMbIvohMz/i8I9040M/5jce2/beBx+8ehnj" +
            "zQsbr/dXne3Hfuj9/r/8X/3P2h/4r/4e+fW/90sFTN7+k9WH0IOlWM671X0JdmP12lllOIpv6UvykBGrNV2xcGKZ5mhbnV6pcPLW" +
            "+295i61ccpUjpMhrFrH4lno3hyqKU4FEjLz3W6iuvr52zEXgZvU8vLmFed5NgrZtw5fnZrfK+bZtZ85ruTfrVmx/ufVmKLHrw7Yx" +
            "j4Pn8czeXzDOgwk87DtP1yf6pROnl4bTHggm43oyOFHasnkstULmymHDGbqaqAjVoar6xHHMk8u+VQkIOOdcjtuVEIwJvQlj9aoQ" +
            "Uc4xcWDrnWM44aVtKZcAx1OJHOz7xnEddz3dOAe6DHVZTV1iKWxKwVK9Am/2+tdwelO6bsyc5QbuQQnvjBlOpq/0ZFnZS9lCam7V" +
            "udgnkPRtJ3yUIl+XFG81pxFZ3ZZvBtGyumJZSb+6NkYeCJovt50g89I1VdL3Tef7+z4eX/Xjd/6ubz//sT/+x9786g8+/erf+/f+" +
            "d59/99efPzvy8umb0X5wyPMPnrHPtG9f5OT1s4xn91fHr//Qr09+/u0kvJmyyJ/+039af+M3fsM+++yz7ejHZTIfLe2lPx3vdfQb" +
            "+67fuJ7zg621b/zIx996tau8PJ+/eLmLXt7rfRe/9m//rpftz/25/4H+iZ/8I+rnkLTqN+eL8lVmow4zFhjCOwNaqomMZWcu1S47" +
            "vBJlW9b4aUnMQL1sD4ZP7JYfLl0amUQ4aLJaA1Zx1curJdcOWhHuxGaszr1ztdxaHWHnrd3aQniXBXosdkWk00XLBhCYMrGsB9WT" +
            "Yrz0jfOYtGbs+85xnIyY7Nu+KGMVqnvMaiSCYnuvjkwxl5o+2LdWPifLIMG9zHL7duE8nsvPdNlf+Jgc03nYCgk+54G1msgW1Y3K" +
            "vexupwdPI7jsEE2r5fe4suvOiMn1eWLaGDPRVpzLkhbl8qIp3ulYJIszJjOi+v0tqdtR/U6q7VlWI9VqeU5xOGdyPQ/CHFzxLF1p" +
            "a/WIXq9v1qL1SDDL0e7WMVyFOcpgbNseOVcx+tIa59NJWGBW4eaRc9l11TO5R+NcIMyy/KrFUsqffaNQaFFLxXNvEZcWfnn/Mi+P" +
            "r87f/+N/+PoHf+IPP//cz/6t1//bf///8NX3Pj2+ENk/f32dn4Vtn5/JF963L2Pkm+cvxvP5+Hj+6I9+Z/z8z9990u6TsCbi/xrh" +
            "r6H8BsZnbOxsl2ceY2wvzOOlRr6KB3vvR7/18XsW/mqe42WX83FTvWzB5WL0b7TZPvrmo/3+P/BfUS3xptwUBqBl2CvVElG01PdV" +
            "d1GaLb/TZTVhaqjdWmIHdNBooFLu3ZQI10ShL9MpLYmmWnXfKUdppavcjf8t7W4aa6tVmGjZMPTVT7EvBrggaGul0shCCDVAFsuG" +
            "1aCkLWsG6EUyJhin07cNg7tXp3rRzsrv3cDh9KOs6n11ItYyaHJPdFSF/hiTfW+Mp4EbbFa9EtQ6Kkb45BxjJfgBo9qElc7Oy9Vb" +
            "Vr59M8WKyZnVQiC9Gm0+HXM5UwfNduYsuxJcYTwzVi95axDXIjfMpYnMLCv7cMVj4F795sOdYKC6VUtvLVe0ijIoRHX98fCywIwy" +
            "V7oteI6jGlyHrXNPTGtR1ViWLccs4baWO4Aug4DeNiwbVy+gbJOGQ4mgtRE+iwDQ35YyUhfB/qad7ZqbZl6sx6tvvJq/88d+9/j9" +
            "P/mT56Bff+b/9P+4/r//4v/n9cH2+vkcX84hX819+/I8+5dof/Pl8+snHp+uv/ZrHAtH9zsV+Z1QlHd3RP50TcQf+uqHWv/oeRfv" +
            "ly++8/rBPR6/+SPfepExXnz26fdevHy4vNgiLxo82Obbg7T+gdNfvlQNC92aiqrS2kbTYo+wNVpTGopujaYs+4dGU6VtrWoyNLTV" +
            "z/XZBlutTK2t3zUttXNbx2jUhFGlaf29LdYKl1Z2Pa2xrd/TlCKoNHTb6ly00VqrvnnruNtisagqbdNVM1rfRaNtSt9KM0jU9xI3" +
            "97p3TF2pSVHo0623wI3fVz0e7n90+UjGavmkd2Ov9VXLuvn2fbe/Z9nmubbqQMzJmOUCx5zLxgI6pYebBOiFOK/EdaK6MedZX3Uu" +
            "tHZd75wnEWflydrgPJlaeShRxHHOqgtqa8Q8701P4pw1HKt3POg6xlyOd2UPUvZJcxlRl7o9ls3h1AmcMLcypdhY/QlrnGuzjepj" +
            "uYZia7qGMFbvB5ZCvrpDxTJZOudc975ePyk2lmoZYDezvLx8yH2/RNt2vw4dP/93fuH8C//Pv3T9zj/+9Jrbq6fnczylxGvv+uYY" +
            "+vR0nU9vNrue55vjxQvOX//14ne9cyd/20nIfSJ+gv7IZ7SHhw/6957G9p72y+Vil+9+9/sX29vDpu3y0PXSmu0mue2ifT/dNk27" +
            "7CZpKoahvVzPN6q0YHbr41YOWNDBnI5BrwekIFDFOmhsWD/XN7xtj2VmterdtGwGvdv6tJWjHIpZ4HrBrKwYgyKKm9VOvPyOMYtS" +
            "QOjtG5bxfV8/bbWGGb3Oq1oforata4OBQpTygr1Xi9oF+/t9EbxNtKJLMZbKiyiPfVvWGq7l1LX6vCvGOMumonxL3/njDv2CxWC4" +
            "owRfm9EeK9Rbh8W4Pp3QYWPjzThr3P127X77Z52+LzNmL7ULxb7jWq0q1mFW/TcqwnCP281cRA2g1wLlHmxr7E8vyxIcrO/rEY27" +
            "C0r3dQ19vb6MfM1ugWXcSy51f8Ctxnxb713DVuM8FofEitRd/oPBdtlXQ9u1XflAU3KmSxPymJGfP7+O3/zOJ/4bv/md8b1/4rM/" +
            "2JH2jeuYes0zr9Guz2+ex1X7cX19vnc89y/Hy5eMX/u1++73tQn4z5qE//RkXOf+8Y9/3B5eP/Tr9Qdba9tmj23T3bctbZcZXUT7" +
            "ptbEs2nZM4s5zExprR7B+86wlqTG23/f/tgsQovdJ6K/0z7qVuM32lK+3zeb9QZjwmxf+0D7py5vAjsVlKxvsK/PD3vn8O2dF6fD" +
            "xeb6lkZbOaJZ42jz7fet65pM2lyX2Nr9uyZfv27/2tWWRq++yblOaFTuOKcxOSofam2NwNtxqwOvb7ofl3UOb88bn/ehdxybt2ln" +
            "XxvX+e6QvXPfDt6ZfO+e/2+5n6zQ1d99rf2WKGF+7crvRmT3w677YlZrzf3f7x7Dv/Z4fP0U3l5ofa+/Pfnpbz9De3tf7qdW61a2" +
            "qrSkrybFbWsztc/nmON0zr1dDnE9r1s7v/zsOI/t9fl7duYXL/Bf/uWvhZ/52002/jmTUQH58R//cf3yy1+0Fy8+amYP/XrdmtnZ" +
            "z3P01qLNGc28teypLVJPTmmJrOVLOoO1P9wXx/u2N9aLY9Dp0NcLA+id22f7105tfbBTn2HAuG2j4+vfzTvv+S2H/mf9ub0+en3m" +
            "/r7x7uf6P/WhPsY/+1jvfnj0+s3tevs6wrid6LruMdYQjLfjcxuTd4653vb1o/XOGGP98t3PjK8da/Svj81457Pv3pbfegq8e770" +
            "+ufXhnvw9bPqb8etvx2O8e5bxu383rmn6zyegMe3g8wYb7+kr3u+HhV4Wveg969d49fv3Tsvfe3B+vo5dwZPDDZ62YFOiWcZ6VPC" +
            "5/CryuzznG9M5tZ1xKc6Dns9rxfG5YL/2q/dd77fdgIC/P8BNt0KbjrfblwAAAAASUVORK5CYII=";
}
