package com.gitee.huanminabc.nullchain.leaf.stream;

import com.gitee.huanminabc.nullchain.Null;
import com.gitee.huanminabc.nullchain.common.*;
import com.gitee.huanminabc.nullchain.common.function.NullConsumer2;
import com.gitee.huanminabc.nullchain.common.function.NullFun;
import com.gitee.huanminabc.nullchain.core.NullChain;
import static com.gitee.huanminabc.nullchain.common.NullLog.*;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.BinaryOperator;
import java.util.function.Consumer;
import java.util.function.IntFunction;
import java.util.function.Predicate;
import java.util.stream.*;

/**
 * Null流操作基础实现类
 * 
 * @param <T> 流中元素的类型
 * @author huanmin
 * @since 1.0.0
 * @version 1.1.1
 */
public class NullStreamBase<T> extends NullKernelAsyncAbstract<T> implements NullStream<T> {
    public NullStreamBase(StringBuilder linkLog, NullTaskList taskList) {
        super(linkLog, taskList);
    }

    @Override
    public NullStream<T> parallel() {
        this.taskList.add((value) -> {
            if (!(value instanceof Stream)) {
                throw new NullChainException(linkLog.append(STREAM_PARALLEL_VALUE_NOT_STREAM).toString());
            }
            T parallel = (T) ((Stream) value).parallel();
            return NullBuild.noEmpty(parallel);
        });
        return NullBuild.busyStream(this);

    }

    @Override
    public <R> NullStream<R> map(NullFun<? super T, ? extends R> mapper) {
        this.taskList.add((value) -> {
            if (mapper == null) {
                throw new NullChainException(linkLog.append(STREAM_MAP_Q).append("mapper must not be null").toString());
            }
            Stream<R> stream;
            try {
                // 每个元素只调用一次 mapper，再排除映射为空的元素
                // 显式保留目标类型 R，避免 JDK 17 对通配符 mapper 的捕获类型推断失败
                stream = ((Stream<T>) value).<R>map(item -> mapper.apply(item)).filter(item -> Null.non(item));
            } catch (Exception e) {
                linkLog.append(STREAM_MAP_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            linkLog.append(STREAM_MAP_ARROW);
            return NullBuild.noEmpty(stream);
        });
        return NullBuild.busyStream(this);
    }


    @Override
    public NullIntStream mapToInt(NullFun<? super T, ? extends Integer> mapper) {
        this.taskList.add((value) -> {
            if (mapper == null) {
                throw new NullChainException(linkLog.append(STREAM_MAP_TO_INT_Q).append("mapper must not be null").toString());
            }
            IntStream stream;
            try {
                //对mapper进行加强,如果返回的是空那么默认0
                stream = ((Stream) value).mapToInt((data) -> {
                    Integer apply = mapper.apply((T) data);
                    return apply == null ? 0 : apply;
                });
            } catch (Exception e) {
                linkLog.append(STREAM_MAP_TO_INT_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            linkLog.append(STREAM_MAP_TO_INT_ARROW);
            return NullBuild.noEmpty(stream);
        });
        return NullBuild.busyIntStream(this);
    }

    @Override
    public NullLongStream mapToLong(NullFun<? super T, ? extends Long> mapper) {
        this.taskList.add((value) -> {
            if (mapper == null) {
                throw new NullChainException(linkLog.append(STREAM_MAP_TO_LONG_Q).append("mapper must not be null").toString());
            }
            LongStream stream;
            try {
                //对mapper进行加强,如果返回的是空那么默认0L
                stream = ((Stream) value).mapToLong((data) -> {
                    Long apply = mapper.apply((T) data);
                    return apply == null ? 0L : apply;
                });
            } catch (Exception e) {
                linkLog.append(STREAM_MAP_TO_LONG_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            linkLog.append(STREAM_MAP_TO_LONG_ARROW);
            return NullBuild.noEmpty(stream);
        });
        return NullBuild.busyLongStream(this);
    }

    @Override
    public NullDoubleStream mapToDouble(NullFun<? super T, ? extends Double> mapper) {
        this.taskList.add((value) -> {
            if (mapper == null) {
                throw new NullChainException(linkLog.append(STREAM_MAP_TO_DOUBLE_Q).append("mapper must not be null").toString());
            }
            DoubleStream stream;
            try {
                //对mapper进行加强,如果返回的是空那么默认0.0
                stream = ((Stream) value).mapToDouble((data) -> {
                    Double apply = mapper.apply((T) data);
                    return apply == null ? 0.0 : apply;
                });
            } catch (Exception e) {
                linkLog.append(STREAM_MAP_TO_DOUBLE_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            linkLog.append(STREAM_MAP_TO_DOUBLE_ARROW);
            return NullBuild.noEmpty(stream);
        });
        return NullBuild.busyDoubleStream(this);
    }


    @Override
    public NullStream<T> filter(Predicate<? super T> predicate) {
        this.taskList.add((value) -> {
            if (predicate == null) {
                throw new NullChainException(linkLog.append(STREAM_FILTER_Q).append("predicate must not be null").toString());
            }
            T stream;
            try {
                stream = (T) ((Stream) value).filter(predicate);
            } catch (Exception e) {
                linkLog.append(STREAM_FILTER_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            linkLog.append(STREAM_FILTER_ARROW);
            return NullBuild.noEmpty(stream);
        });
        return NullBuild.busyStream(this);
    }

    @Override
    public NullStream<T> sorted() {
        this.taskList.add((value) -> {
            T stream;
            try {
                stream = (T) ((Stream) value).sorted();
            } catch (Exception e) {
                linkLog.append(STREAM_SORTED_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            linkLog.append(STREAM_SORTED_ARROW);
            return NullBuild.noEmpty(stream);
        });
        return NullBuild.busyStream(this);
    }

    @Override
    public NullStream<T> sorted(Comparator<? super T> comparator) {
        this.taskList.add((value) -> {
            T stream;
            try {
                stream = (T) ((Stream) value).sorted(comparator);
            } catch (Exception e) {
                linkLog.append(STREAM_SORTED_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            linkLog.append(STREAM_SORTED_ARROW);
            return NullBuild.noEmpty(stream);
        });
        return NullBuild.busyStream(this);

    }

    @Override
    public NullStream<T> distinct() {
        this.taskList.add((value) -> {
            T stream;
            try {
                stream = (T) ((Stream) value).distinct();
            } catch (Exception e) {
                linkLog.append(STREAM_DISTINCT_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            linkLog.append(STREAM_DISTINCT_ARROW);
            return NullBuild.noEmpty(stream);
        });
        return NullBuild.busyStream(this);
    }

    @Override
    public NullStream<T> limit(long maxSize) {
        this.taskList.add((value) -> {
            if (maxSize < 0) {
                throw new NullChainException(linkLog.append(STREAM_LIMIT_Q).append("maxSize must be greater than 0").toString());
            }
            T stream;
            try {
                stream = (T) ((Stream) value).limit(maxSize);
            } catch (Exception e) {
                linkLog.append(STREAM_LIMIT_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            linkLog.append(STREAM_LIMIT_ARROW);
            return NullBuild.noEmpty(stream);
        });
        return NullBuild.busyStream(this);
    }

    @Override
    public NullStream<T> skip(long n) {
        this.taskList.add((value) -> {
            if (n < 0) {
                throw new NullChainException(linkLog.append(STREAM_SKIP_Q).append("n must be greater than 0").toString());
            }
            T stream;
            try {
                stream = (T) ((Stream) value).skip(n);
            } catch (Exception e) {
                linkLog.append(STREAM_SKIP_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            linkLog.append(STREAM_SKIP_ARROW);
            return NullBuild.noEmpty(stream);
        });
        return NullBuild.busyStream(this);
    }

    @Override
    public NullStream<T> peek(Consumer<? super T> action) {
        this.taskList.add((value) -> {
            if (action == null) {
                throw new NullChainException(linkLog.append(STREAM_THEN_Q).append("action must not be null").toString());
            }
            T stream;
            try {
                stream = (T) ((Stream) value).peek(action);
            } catch (Exception e) {
                linkLog.append(STREAM_THEN_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            linkLog.append(STREAM_THEN_ARROW);
            return NullBuild.noEmpty(stream);
        });
        return NullBuild.busyStream(this);
    }


    @Override
    public <R> NullStream<R> flatMap(NullFun<? super T, ? extends NullStream<? extends R>> mapper) {
        this.taskList.add((value) -> {
            if (mapper == null) {
                throw new NullChainException(linkLog.append(STREAM_FLATMAP_Q).append("mapper must not be null").toString());
            }
            Stream<R> stream;
            try {
                // mapper 返回包装流，展开时先执行包装并取出底层 JDK Stream
                stream = ((Stream<T>) value).flatMap(data -> unwrapStream(mapper.apply(data)));
            } catch (Exception e) {
                linkLog.append(STREAM_FLATMAP_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            linkLog.append(STREAM_FLATMAP_ARROW);
            return NullBuild.noEmpty(stream);
        });
        return NullBuild.busyStream(this);
    }

    /**
     * 执行并展开 flatMap 返回的包装流。
     *
     * @param nullStream 包装流
     * @param <R> 元素类型
     * @return 底层 JDK Stream，包装为空时返回空流
     */
    @SuppressWarnings("unchecked")
    private static <R> Stream<R> unwrapStream(NullStream<? extends R> nullStream) {
        if (nullStream == null) {
            return Stream.empty();
        }
        if (nullStream instanceof NullStreamBase) {
            NullTaskList.NullNode<Object> node = ((NullStreamBase<?>) nullStream).taskList.runTaskAll();
            if (node == null || node.isNull || !(node.value instanceof Stream)) {
                return Stream.empty();
            }
            return (Stream<R>) node.value;
        }
        // 非基础实现没有底层流访问入口，通过公开终结方法展开
        List<? extends R> list = nullStream.toList();
        return list == null ? Stream.empty() : (Stream<R>) list.stream();
    }

    @Override
    public NullIntStream flatMapToInt(NullFun<? super T, ? extends NullIntStream> mapper) {
        this.taskList.add((value) -> {
            if (mapper == null) {
                throw new NullChainException(linkLog.append(STREAM_FLATMAP_TO_INT_Q).append("mapper must not be null").toString());
            }
            IntStream stream;
            try {
                stream = ((Stream) value).flatMapToInt((data) -> {
                    NullIntStream nullIntStream = mapper.apply((T) data);
                    if (nullIntStream == null) {
                        return IntStream.empty();
                    }
                    // 将 NullIntStream 转换为 NullIntStreamBase 以访问 taskList
                    if (nullIntStream instanceof NullIntStreamBase) {
                        NullIntStreamBase base = (NullIntStreamBase) nullIntStream;
                        NullTaskList.NullNode<Object> node = base.taskList.runTaskAll();
                        if (node.isNull) {
                            return IntStream.empty();
                        }
                        return  node.value;
                    }
                    return IntStream.empty();
                });
            } catch (Exception e) {
                linkLog.append(STREAM_FLATMAP_TO_INT_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            linkLog.append(STREAM_FLATMAP_TO_INT_ARROW);
            return NullBuild.noEmpty(stream);
        });
        return NullBuild.busyIntStream(this);
    }

    @Override
    public NullLongStream flatMapToLong(NullFun<? super T, ? extends NullLongStream> mapper) {
        this.taskList.add((value) -> {
            if (mapper == null) {
                throw new NullChainException(linkLog.append(STREAM_FLATMAP_TO_LONG_Q).append("mapper must not be null").toString());
            }
            LongStream stream;
            try {
                stream = ((Stream) value).flatMapToLong((data) -> {
                    NullLongStream nullLongStream = mapper.apply((T) data);
                    if (nullLongStream == null) {
                        return LongStream.empty();
                    }
                    // 将 NullLongStream 转换为 NullLongStreamBase 以访问 taskList
                    if (nullLongStream instanceof NullLongStreamBase) {
                        NullLongStreamBase base = (NullLongStreamBase) nullLongStream;
                        NullTaskList.NullNode<Object> node = base.taskList.runTaskAll();
                        if (node.isNull) {
                            return LongStream.empty();
                        }
                        return  node.value;
                    }
                    return LongStream.empty();
                });
            } catch (Exception e) {
                linkLog.append(STREAM_FLATMAP_TO_LONG_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            linkLog.append(STREAM_FLATMAP_TO_LONG_ARROW);
            return NullBuild.noEmpty(stream);
        });
        return NullBuild.busyLongStream(this);
    }

    @Override
    public NullDoubleStream flatMapToDouble(NullFun<? super T, ? extends NullDoubleStream> mapper) {
        this.taskList.add((value) -> {
            if (mapper == null) {
                throw new NullChainException(linkLog.append(STREAM_FLATMAP_TO_DOUBLE_Q).append("mapper must not be null").toString());
            }
            DoubleStream stream;
            try {
                stream = ((Stream) value).flatMapToDouble((data) -> {
                    NullDoubleStream nullDoubleStream = mapper.apply((T) data);
                    if (nullDoubleStream == null) {
                        return DoubleStream.empty();
                    }
                    // 将 NullDoubleStream 转换为 NullDoubleStreamBase 以访问 taskList
                    if (nullDoubleStream instanceof NullDoubleStreamBase) {
                        NullDoubleStreamBase base = (NullDoubleStreamBase) nullDoubleStream;
                        NullTaskList.NullNode<Object> node = base.taskList.runTaskAll();
                        if (node.isNull) {
                            return DoubleStream.empty();
                        }
                        return  node.value;
                    }
                    return DoubleStream.empty();
                });
            } catch (Exception e) {
                linkLog.append(STREAM_FLATMAP_TO_DOUBLE_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            linkLog.append(STREAM_FLATMAP_TO_DOUBLE_ARROW);
            return NullBuild.noEmpty(stream);
        });
        return NullBuild.busyDoubleStream(this);
    }

    @Override
    public <R, A> R collect(Collector<? super T, A, R> collector) {
        if (collector == null) {
            throw new NullChainException(linkLog.append(STREAM_COLLECT_COLLECTOR_NULL).toString());
        }
        NullTaskList.NullNode<Object> objectNullNode = taskList.runTaskAll();
        if (objectNullNode.isNull) {
            return (R) collector.supplier().get();
        }
        Stream<T> preValue = (Stream<T>) objectNullNode.value;
        R result;
        try {
            result = preValue.collect(collector);
        } catch (Exception e) {
            linkLog.append(STREAM_COLLECT_Q);
            throw NullReflectionKit.addRunErrorMessage(e, linkLog);
        }
        return result;
    }

    @Override
    public List<T> toList() {
        NullTaskList.NullNode<Object> objectNullNode = taskList.runTaskAll();
        if (objectNullNode.isNull) {
            return new ArrayList<>();
        }
        Stream<T> preValue = (Stream<T>) objectNullNode.value;
        ArrayList<T> result;
        try {
            result = preValue.collect(Collectors.toCollection(ArrayList::new));
        } catch (Exception e) {
            linkLog.append(STREAM_TO_LIST_Q);
            throw NullReflectionKit.addRunErrorMessage(e, linkLog);
        }
        linkLog.append(STREAM_TO_LIST_ARROW);
        return result;
    }

    @Override
    public Set<T> toSet() {
        NullTaskList.NullNode<Object> objectNullNode = taskList.runTaskAll();
        if (objectNullNode.isNull) {
            return new HashSet<>();
        }
        Stream<T> preValue = (Stream<T>) objectNullNode.value;
        HashSet<T> result;
        try {
            result = preValue.collect(Collectors.toCollection(HashSet::new));
        } catch (Exception e) {
            linkLog.append(STREAM_TO_SET_Q);
            throw NullReflectionKit.addRunErrorMessage(e, linkLog);
        }
        linkLog.append(STREAM_TO_SET_ARROW);
        return result;
    }

    @Override
    public NullChain<T> max(Comparator<? super T> comparator) {
        this.taskList.add((preValue) -> {
            if (comparator == null) {
                throw new NullChainException(linkLog.append(STREAM_MAX_Q).append("comparator must not be null").toString());
            }
            Optional max;
            try {
                max = ((Stream) preValue).max(comparator);
            } catch (Exception e) {
                linkLog.append(STREAM_MAX_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            if (!max.isPresent()) {
                return NullBuild.empty();
            }
            linkLog.append(STREAM_MAX_ARROW);
            return NullBuild.noEmpty((T) max.get());
        });
        return NullBuild.busy(this);
    }

    @Override
    public NullChain<T> findFirst() {
        this.taskList.add((preValue) -> {
            Optional first;
            try {
                first = ((Stream) preValue).findFirst();
            } catch (Exception e) {
                linkLog.append(STREAM_FIND_FIRST_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            if (!first.isPresent()) {
                return NullBuild.empty();
            }
            linkLog.append(STREAM_FIND_FIRST_ARROW);
            return NullBuild.noEmpty((T) first.get());
        });
        return NullBuild.busy(this);
    }

    @Override
    public NullChain<T> findAny() {
        this.taskList.add((preValue) -> {
            Optional any;
            try {
                any = ((Stream) preValue).findAny();
            } catch (Exception e) {
                linkLog.append(STREAM_FIND_ANY_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            if (!any.isPresent()) {
                return NullBuild.empty();
            }
            linkLog.append(STREAM_FIND_ANY_ARROW);
            return NullBuild.noEmpty((T) any.get());
        });
        return NullBuild.busy(this);
    }

    @Override
    public NullChain<T> reduce(BinaryOperator<T> accumulator) {
        this.taskList.add((preValue) -> {
            if (accumulator == null) {
                throw new NullChainException(linkLog.append(STREAM_REDUCE_Q).append("accumulator must not be null").toString());
            }
            Optional reduce;
            try {
                reduce = ((Stream) preValue).reduce((a, b) -> {
                    if (b == null) {
                        //判断a是什么类型的然后给默认值
                        if (a instanceof BigDecimal) {
                            return (T) BigDecimal.ZERO;
                        } else if (a instanceof Integer) {
                            return (T) Integer.valueOf(0);
                        } else if (a instanceof Long) {
                            return (T) Long.valueOf(0);
                        } else if (a instanceof Double) {
                            return (T) Double.valueOf(0.0);
                        } else if (a instanceof Float) {
                            return (T) Float.valueOf(0.0f);
                        } else if (a instanceof Short) {
                            return (T) Short.valueOf((short) 0);
                        } else if (a instanceof Byte) {
                            return (T) Byte.valueOf((byte) 0);
                        } else if (a instanceof Character) {
                            return (T) Character.valueOf((char) 0);
                        } else if (a instanceof String) {
                            return "";
                        } else {
                            //如果是其他类型那么就返回null
                            return null;
                        }

                    }
                    return accumulator.apply((T) a, (T) b);
                });
            } catch (Exception e) {
                linkLog.append(STREAM_REDUCE_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            if (!reduce.isPresent()) {
                return NullBuild.empty();
            }
            linkLog.append(STREAM_REDUCE_ARROW);
            return NullBuild.noEmpty((T) reduce.get());
        });
        return NullBuild.busy(this);
    }

    @Override
    public NullChain<T> reduce(T identity, BinaryOperator<T> accumulator) {
        this.taskList.add((preValue) -> {
            if (identity == null) {
                throw new NullChainException(linkLog.append(STREAM_REDUCE_Q).append("identity must not be null").toString());
            }
            if (accumulator == null) {
                throw new NullChainException(linkLog.append(STREAM_REDUCE_Q).append("accumulator must not be null").toString());
            }
            T reduce;
            try {
                reduce = (T) ((Stream) preValue).reduce(identity, (a, b) -> {
                    ;
                    if (b == null) {
                        return identity;
                    }
                    return accumulator.apply((T) a, (T) b);
                });
            } catch (Exception e) {
                linkLog.append(STREAM_REDUCE_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            linkLog.append(STREAM_REDUCE_ARROW);
            return NullBuild.noEmpty(reduce);
        });
        return NullBuild.busy(this);
    }

    @Override
    public Long count() {
        NullTaskList.NullNode<Object> objectNullNode = taskList.runTaskAll();
        if (objectNullNode.isNull) {
            return 0L;
        }
        Stream<T> preValue = (Stream<T>) objectNullNode.value;
        return preValue.count();

    }

    @Override
    public NullChain<T> min(Comparator<? super T> comparator) {
        this.taskList.add((preValue) -> {
            if (comparator == null) {
                throw new NullChainException(linkLog.append(STREAM_MIN_Q).append("comparator must not be null").toString());
            }
            Optional<T> min;
            try {
                min = ((Stream) preValue).min(comparator);
            } catch (Exception e) {
                linkLog.append(STREAM_MIN_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
            if (!min.isPresent()) {
                return NullBuild.empty();
            }
            linkLog.append(STREAM_MIN_ARROW);
            return NullBuild.noEmpty(min.get());
        });
        return NullBuild.busy(this);
    }

    @Override
    public Boolean allMatch(Predicate<? super T> predicate) {
        NullTaskList.NullNode<Object> objectNullNode = taskList.runTaskAll();
        if (objectNullNode.isNull) {
            return false;
        }
        if (predicate == null) {
            throw new NullChainException(linkLog.append(STREAM_ALL_MATCH_Q).append("predicate must not be null").toString());
        }
        boolean stream;
        try {
            stream = ((Stream) objectNullNode.value).allMatch(predicate);
        } catch (Exception e) {
            linkLog.append(STREAM_ALL_MATCH_Q);
            throw NullReflectionKit.addRunErrorMessage(e, linkLog);
        }
        linkLog.append(STREAM_ALL_MATCH_ARROW);
        return stream;
    }

    @Override
    public Boolean anyMatch(Predicate<? super T> predicate) {
        NullTaskList.NullNode<Object> objectNullNode = taskList.runTaskAll();
        if (objectNullNode.isNull) {
            return false;
        }
        if (predicate == null) {
            throw new NullChainException(linkLog.append(STREAM_ANY_MATCH_Q).append("predicate must not be null").toString());
        }
        boolean stream;
        try {
            stream = ((Stream) objectNullNode.value).anyMatch(predicate);
        } catch (Exception e) {
            linkLog.append(STREAM_ANY_MATCH_Q);
            throw NullReflectionKit.addRunErrorMessage(e, linkLog);
        }
        linkLog.append(STREAM_ANY_MATCH_ARROW);
        return stream;
    }

    @Override
    public Boolean noneMatch(Predicate<? super T> predicate) {
        NullTaskList.NullNode<Object> objectNullNode = taskList.runTaskAll();
        if (objectNullNode.isNull) {
            return true; //如果是空链那么默认返回true
        }
        if (predicate == null) {
            throw new NullChainException(linkLog.append(STREAM_NONE_MATCH_Q).append("predicate must not be null").toString());
        }
        boolean stream;
        try {
            stream = ((Stream) objectNullNode.value).noneMatch(predicate);
        } catch (Exception e) {
            linkLog.append(STREAM_NONE_MATCH_Q);
            throw NullReflectionKit.addRunErrorMessage(e, linkLog);
        }
        linkLog.append(STREAM_NONE_MATCH_ARROW);
        return stream;
    }

    @Override
    public void forEach(Consumer<? super T> action) {
        taskList.runTaskAll((nullChainBase) -> {
            if (action == null) {
                linkLog.append(STREAM_FOR_EACH_Q).append("action must not be null");
                throw new NullChainException(linkLog.toString());
            }
            try {
                if (!nullChainBase.isNull) {
                    ((Stream) nullChainBase.value).forEach(action);
                }
            } catch (Exception e) {
                linkLog.append(STREAM_FOR_EACH_Q);
                throw NullReflectionKit.addRunErrorMessage(e, linkLog);
            }
        }, null);
    }

    @Override
    public Object[] toArray() {
        NullTaskList.NullNode<Object> objectNullNode = taskList.runTaskAll();
        if (objectNullNode.isNull) {
            return new Object[0];
        }
        Stream<T> preValue = (Stream<T>) objectNullNode.value;
        Object[] result;
        try {
            result = preValue.toArray();
        } catch (Exception e) {
            linkLog.append(STREAM_TO_ARRAY_Q);
            throw NullReflectionKit.addRunErrorMessage(e, linkLog);
        }
        linkLog.append(STREAM_TO_ARRAY_ARROW);
        return result;
    }

    @Override
    public <A> A[] toArray(IntFunction<A[]> generator) {
        if (generator == null) {
            throw new NullChainException(linkLog.append(STREAM_TO_ARRAY_Q).append("generator must not be null").toString());
        }
        NullTaskList.NullNode<Object> objectNullNode = taskList.runTaskAll();
        if (objectNullNode.isNull) {
            return generator.apply(0);
        }
        Stream<T> preValue = (Stream<T>) objectNullNode.value;
        A[] result;
        try {
            result = preValue.toArray(generator);
        } catch (Exception e) {
            linkLog.append(STREAM_TO_ARRAY_Q);
            throw NullReflectionKit.addRunErrorMessage(e, linkLog);
        }
        linkLog.append(STREAM_TO_ARRAY_ARROW);
        return result;
    }
}