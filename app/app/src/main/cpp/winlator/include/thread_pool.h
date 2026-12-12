#ifndef WINLATOR_THREAD_POOL_H
#define WINLATOR_THREAD_POOL_H

#include <pthread.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdlib.h>

// Worker tasks (pipeline creation in particular) deserialize client controlled
// counts straight into stack arrays, so workers must not run on the default
// 1 MiB Android thread stack.
#ifndef THREAD_POOL_WORKER_STACK_SIZE
#define THREAD_POOL_WORKER_STACK_SIZE (4 * 1024 * 1024)
#endif

typedef struct ThreadPool_Task {
    void (*func)(void* param);
    void* param;
    void* next;
} ThreadPool_Task;

typedef struct ThreadPool {
    uint8_t numThreads;
    uint8_t numThreadsWorking;
    bool running;
    pthread_mutex_t taskMutex;
    pthread_cond_t taskCond;
    pthread_mutex_t threadCountMutex;
    pthread_cond_t threadIdleCond;
    atomic_int pendingTasks;
    ThreadPool_Task* firstTask;
    ThreadPool_Task* lastTask;
    pthread_t* threads;
    int threadCount;
} ThreadPool;

// Caller must hold threadPool->taskMutex.
static inline ThreadPool_Task* ThreadPool_getTask(ThreadPool* threadPool) {
    if (!threadPool) return NULL;
    ThreadPool_Task* task = threadPool->firstTask;
    if (!task) return NULL;

    if (!task->next) {
        threadPool->firstTask = NULL;
        threadPool->lastTask  = NULL;
    }
    else threadPool->firstTask = task->next;
    return task;
}

static inline void* threadPoolWorker(void* param) {
    ThreadPool* threadPool = param;

    while (1) {
        pthread_mutex_lock(&threadPool->taskMutex);

        while (!threadPool->firstTask && threadPool->running) {
            pthread_cond_wait(&threadPool->taskCond, &threadPool->taskMutex);
        }

        // Either a task is queued or the pool is shutting down. ThreadPool_destroy
        // clears the queue and flips `running` inside this very critical section, so
        // a NULL task here can only mean shutdown.
        ThreadPool_Task* task = threadPool->firstTask ? ThreadPool_getTask(threadPool) : NULL;
        pthread_mutex_unlock(&threadPool->taskMutex);

        if (!task) break;

        pthread_mutex_lock(&threadPool->threadCountMutex);
        threadPool->numThreadsWorking++;
        pthread_mutex_unlock(&threadPool->threadCountMutex);

        task->func(task->param);
        free(task);

        pthread_mutex_lock(&threadPool->threadCountMutex);
        threadPool->numThreadsWorking--;
        atomic_fetch_sub_explicit(&threadPool->pendingTasks, 1, memory_order_release);
        pthread_cond_broadcast(&threadPool->threadIdleCond);
        pthread_mutex_unlock(&threadPool->threadCountMutex);
    }

    // Note: numThreads is NOT decremented here. Doing so before the final unlock
    // let ThreadPool_wait() return and destroy threadCountMutex while this thread
    // was still inside pthread_cond_broadcast()/pthread_mutex_unlock(), which
    // bionic reports as "pthread_mutex_lock called on a destroyed mutex".
    // Teardown joins the workers instead (see ThreadPool_destroy).
    return NULL;
}

static inline ThreadPool* ThreadPool_init(int numThreads) {
    ThreadPool* threadPool = calloc(1, sizeof(ThreadPool));
    // Workers are joined, not detached, so ThreadPool_destroy can guarantee they
    // are gone before any mutex is destroyed.
    threadPool->threads = numThreads > 0 ? calloc(numThreads, sizeof(pthread_t)) : NULL;
    threadPool->threadCount = 0;
    threadPool->numThreads = 0;
    threadPool->numThreadsWorking = 0;
    threadPool->running = true;
    atomic_init(&threadPool->pendingTasks, 0);

    pthread_mutex_init(&threadPool->taskMutex, NULL);
    pthread_mutex_init(&threadPool->threadCountMutex, NULL);
    pthread_cond_init(&threadPool->taskCond, NULL);
    pthread_cond_init(&threadPool->threadIdleCond, NULL);

    pthread_attr_t attr;
    pthread_attr_init(&attr);
    pthread_attr_setstacksize(&attr, THREAD_POOL_WORKER_STACK_SIZE);

    for (int i = 0; i < numThreads; i++) {
        pthread_t thread;
        if (threadPool->threads && pthread_create(&thread, &attr, threadPoolWorker, threadPool) == 0) {
            threadPool->threads[threadPool->threadCount++] = thread;
            threadPool->numThreads++;
        }
    }

    pthread_attr_destroy(&attr);
    return threadPool;
}

static inline void ThreadPool_run(ThreadPool* threadPool, void (*func)(void*), void* param) {
    if (!threadPool) return;

    pthread_mutex_lock(&threadPool->taskMutex);

    if (!threadPool->running) {
        pthread_mutex_unlock(&threadPool->taskMutex);
        return;
    }

    ThreadPool_Task* task = malloc(sizeof(ThreadPool_Task));
    task->func = func;
    task->param = param;
    task->next = NULL;

    if (!threadPool->firstTask) {
        threadPool->firstTask = task;
        threadPool->lastTask = threadPool->firstTask;
    }
    else {
        threadPool->lastTask->next = task;
        threadPool->lastTask = task;
    }

    atomic_fetch_add_explicit(&threadPool->pendingTasks, 1, memory_order_release);
    pthread_cond_signal(&threadPool->taskCond);
    pthread_mutex_unlock(&threadPool->taskMutex);
}

// Waits until every task enqueued so far has finished. `pendingTasks` is bumped
// by ThreadPool_run and only decremented after task->func returned, so this can
// no longer be fooled by a worker that popped a task but has not started it yet.
// It deliberately says nothing about worker liveness: that is ThreadPool_destroy's
// job, via pthread_join.
static inline void ThreadPool_wait(ThreadPool* threadPool) {
    if (!threadPool) return;

    pthread_mutex_lock(&threadPool->threadCountMutex);
    while (atomic_load_explicit(&threadPool->pendingTasks, memory_order_acquire) > 0 ||
           threadPool->numThreadsWorking > 0) {
        pthread_cond_wait(&threadPool->threadIdleCond, &threadPool->threadCountMutex);
    }
    pthread_mutex_unlock(&threadPool->threadCountMutex);
}

static inline void ThreadPool_destroy(ThreadPool* threadPool) {
    if (!threadPool) return;
    pthread_mutex_lock(&threadPool->taskMutex);

    ThreadPool_Task* curr = threadPool->firstTask;
    ThreadPool_Task* next;
    while (curr) {
        next = curr->next;
        free(curr);
        atomic_fetch_sub_explicit(&threadPool->pendingTasks, 1, memory_order_relaxed);
        curr = next;
    }

    threadPool->firstTask = NULL;
    threadPool->lastTask = NULL;
    threadPool->running = false;

    pthread_cond_broadcast(&threadPool->taskCond);
    pthread_mutex_unlock(&threadPool->taskMutex);

    // Drain whatever is still executing before joining.
    ThreadPool_wait(threadPool);

    // Joining is what makes the teardown safe: once every worker has returned
    // from threadPoolWorker it can no longer touch any mutex or the pool itself.
    for (int i = 0; i < threadPool->threadCount; i++) {
        pthread_join(threadPool->threads[i], NULL);
    }

    pthread_mutex_destroy(&threadPool->taskMutex);
    pthread_mutex_destroy(&threadPool->threadCountMutex);
    pthread_cond_destroy(&threadPool->taskCond);
    pthread_cond_destroy(&threadPool->threadIdleCond);

    free(threadPool->threads);
    free(threadPool);
}

#endif