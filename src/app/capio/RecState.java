package app.capio;

import android.content.Context;
import android.content.SharedPreferences;

/** 录制状态：静态 state 与持久化 recState 取「更新过的那个」，避免录制中被误判为空闲 */
public final class RecState {
    public static int current(Context c) {
        int st = RecordService.state;
        try {
            SharedPreferences p = c.getSharedPreferences("capio_settings", Context.MODE_PRIVATE);
            int saved = p.getInt("recState", st);
            // 录制中(2)优先级最高：只要任一处说在录，就按录制中处理
            int best = (st == RecordService.ST_RECORDING || saved == RecordService.ST_RECORDING)
                    ? RecordService.ST_RECORDING : st;
            if (best != saved) p.edit().putInt("recState", best).apply();
            return best;
        } catch (Throwable t) {
            return st;
        }
    }
}
