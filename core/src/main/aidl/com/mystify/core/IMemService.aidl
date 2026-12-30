package com.mystify.core;

interface IMemService {
    // PSS in KB for each pid, positionally aligned with the input.
    long[] getProcessMemoryInfo(in int[] pids) = 1;
    void destroy() = 16777114;
}
