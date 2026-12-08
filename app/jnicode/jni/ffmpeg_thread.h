#ifndef EPMEDIA_FFMPEG_THREAD_H
#define EPMEDIA_FFMPEG_THREAD_H

/* Ownership of argv transfers to the worker only when start succeeds. */
int ffmpeg_thread_run_cmd(int argc, char **argv,
        void (*callback)(int, void *), void *context);
void *ffmpeg_thread_context(void);
void ffmpeg_thread_exit(int result);
int ffmpeg_thread_cancel(void);

#endif
