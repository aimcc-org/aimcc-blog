import { useCallback, useEffect, useState } from "react";
import { message } from "antd";
import { pushService } from "@/services/push";

/** 抓图任务控制：定时抓图开关（存 Redis）与手动立即触发 */
export function useFetchControl() {
  const [scheduleEnabled, setScheduleEnabled] = useState(true);
  const [loadingSchedule, setLoadingSchedule] = useState(true);
  const [togglingSchedule, setTogglingSchedule] = useState(false);
  const [triggering, setTriggering] = useState(false);

  useEffect(() => {
    let active = true;
    async function load() {
      try {
        const enabled = await pushService.getFetchSchedule();
        if (active) {
          setScheduleEnabled(Boolean(enabled));
        }
      } catch {
        // 读取开关失败不阻塞看图
      } finally {
        if (active) {
          setLoadingSchedule(false);
        }
      }
    }
    void load();
    return () => {
      active = false;
    };
  }, []);

  const toggleSchedule = useCallback(async (nextEnabled: boolean) => {
    setTogglingSchedule(true);
    try {
      const saved = await pushService.setFetchSchedule(nextEnabled);
      setScheduleEnabled(Boolean(saved));
      message.success(saved ? "已开启定时抓图" : "已关闭定时抓图");
    } catch (cause) {
      message.error(cause instanceof Error ? cause.message : "切换开关失败");
    } finally {
      setTogglingSchedule(false);
    }
  }, []);

  const triggerNow = useCallback(async () => {
    setTriggering(true);
    try {
      await pushService.triggerFetch();
      message.success("已触发抓图任务，约 1~3 分钟后刷新查看新图");
    } catch (cause) {
      message.error(cause instanceof Error ? cause.message : "触发抓图失败");
    } finally {
      setTriggering(false);
    }
  }, []);

  return {
    scheduleEnabled,
    loadingSchedule,
    togglingSchedule,
    triggering,
    toggleSchedule,
    triggerNow,
  };
}
