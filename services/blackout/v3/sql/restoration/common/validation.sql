CREATE OR REPLACE FUNCTION restoration_number(b jsonb, key text, minimum numeric, maximum numeric, decimals
    integer DEFAULT 0)
RETURNS numeric LANGUAGE plpgsql IMMUTABLE AS $$
#variable_conflict use_variable
DECLARE
    n numeric;

BEGIN
    IF jsonb_typeof(b->key) IS DISTINCT FROM 'number' THEN
        PERFORM fail(400,'invalid_number','Укажите число: '||key);
    END IF;

    n=(b->>key)::numeric;

    IF n<minimum OR n>maximum OR n<>round(n,decimals) THEN
        PERFORM fail(400,'invalid_number','Число вне допустимого диапазона: '||key);
    END IF;

    RETURN n;
END $$;

CREATE OR REPLACE FUNCTION restoration_strings(b jsonb, key text, max_items integer DEFAULT 20)
RETURNS text[] LANGUAGE plpgsql IMMUTABLE AS $$
#variable_conflict use_variable
DECLARE
    result text[]='{}';
    item jsonb;
    value text;

BEGIN
    IF jsonb_typeof(b->key) IS DISTINCT FROM 'array' OR jsonb_array_length(b->key)>max_items THEN
        PERFORM fail(400,'invalid_list','Некорректный список: '||key);
    END IF;

    FOR item IN SELECT * FROM jsonb_array_elements(b->key) LOOP
        IF jsonb_typeof(item)<>'string' THEN
            PERFORM fail(400,'invalid_list');
        END IF;

        value=trim(item#>>'{}');

        IF length(value) NOT BETWEEN 1 AND 200 OR value=ANY(result) THEN
            PERFORM fail(400,'invalid_list','Пустые и повторяющиеся элементы недопустимы');
        END IF;

        result=array_append(result,value);
    END LOOP;

    RETURN result;
END $$;

