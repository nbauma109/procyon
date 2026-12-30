package com.strobel.assembler.ir;

import com.strobel.assembler.metadata.Buffer;
import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertSame;

public class ConstantPoolTest {
    @Test
    public void frozenPoolRetainsExistingStringConstant() {
        final ConstantPool pool = new ConstantPool();
        final ConstantPool.StringConstantEntry existing = pool.getStringConstant("existing");
        pool.freeze();

        assertSame(existing, pool.getStringConstant("existing"));
    }

    @Test
    public void frozenPoolRejectsMissingStringConstant() {
        final ConstantPool pool = new ConstantPool();
        pool.freeze();

        assertNull(pool.getStringConstant("missing"));
    }

    @Test
    public void frozenPoolRejectsMissingNameOrDescriptor() {
        final ConstantPool pool = new ConstantPool();
        pool.getUtf8StringConstant("existing");
        pool.freeze();

        assertNull(pool.getNameAndTypeDescriptor("existing", "I"));
        assertNull(pool.getNameAndTypeDescriptor("missing", "existing"));
    }

    @Test
    public void dynamicConstantsKeepTheirTagWhenWrittenBack() {
        final ConstantPool pool = new ConstantPool();
        final ConstantPool.NameAndTypeDescriptorEntry nameAndType =
            pool.getNameAndTypeDescriptor("invoke", "Ljava/lang/Object;");
        final int index = new ConstantPool.DynamicConstantEntry(pool, 0, nameAndType.index).index;
        final Buffer buffer = new Buffer();
        pool.write(buffer);
        buffer.position(0);

        assertEquals(ConstantPool.Tag.DynamicConstant, ConstantPool.read(buffer).get(index).getTag());
    }
}
